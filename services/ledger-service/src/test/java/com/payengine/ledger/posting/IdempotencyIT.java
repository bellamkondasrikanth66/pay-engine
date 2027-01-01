package com.payengine.ledger.posting;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.payengine.ledger.LedgerServiceApplication;
import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.support.AccountServiceStub;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import com.payengine.observability.Measurements;
import com.payengine.workspace.WorkspaceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static com.payengine.ledger.support.LedgerTestClient.depositBody;
import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.transferBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@IntegrationTest
class IdempotencyIT {

    @Autowired
    private Measurements measurements;

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private AccountServiceStub accountService;

    @Autowired
    private LedgerDatabase database;

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private WireMockServer accountServer;

    private final String key = newKey();

    private final UUID reference = UUID.randomUUID();

    private UUID sender;

    private UUID recipient;

    @BeforeEach
    void openAccounts() {
        sender = ledger.openAccount("100");
        recipient = ledger.openAccount("0");
    }

    @AfterEach
    void balancesMatchJournal() {
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void repeatedDepositReturnsTheOriginalResult() {
        Response original = ledger.deposit(key, depositBody(recipient, "10", reference));

        // The same request written differently: another number format and field order.
        Response replay = ledger.deposit(key, """
                {"referenceId": "%s", "currency": "USD", "amount": 10.00, "accountId": "%s", "description": " "}
                """.formatted(reference, recipient));

        assertReplayOf(original, replay);
        assertThat(ledger.balance(recipient)).isEqualTo("10.00");
    }

    @Test
    void repeatedTransferReturnsTheOriginalResult() {
        String body = transferBody(sender, recipient, "60", reference);
        Response original = ledger.transfer(key, body);
        long posted = measurements.timed("payengine.ledger.postings");
        long replayed = measurements.count("payengine.ledger.postings.replayed");

        // The sender could not afford this a second time.
        assertReplayOf(original, ledger.transfer(key, body));
        assertThat(measurements.timed("payengine.ledger.postings")).isEqualTo(posted);
        assertThat(measurements.count("payengine.ledger.postings.replayed")).isEqualTo(replayed + 1);
        assertThat(ledger.balance(sender)).isEqualTo("40.00");
    }

    @Test
    void keyCannotBeUsedForAnotherRequest() {
        ledger.transfer(key, transferBody(sender, recipient, "10", reference));
        UUID third = ledger.openAccount("0");

        ledger.transfer(key, transferBody(sender, recipient, "11", reference))
                .assertProblem(409, "IDEMPOTENCY_CONFLICT");
        ledger.transfer(key, transferBody(sender, third, "10", reference))
                .assertProblem(409, "IDEMPOTENCY_CONFLICT");
        ledger.transfer(key, transferBody(sender, recipient, "10", UUID.randomUUID()))
                .assertProblem(409, "IDEMPOTENCY_CONFLICT");
        ledger.deposit(key, depositBody(recipient, "10", reference)).assertProblem(409, "IDEMPOTENCY_CONFLICT");

        assertThat(ledger.balance(sender)).isEqualTo("90.00");
    }

    @Test
    void referenceCannotBeUsedWithAnotherKey() {
        String body = transferBody(sender, recipient, "10", reference);
        ledger.transfer(key, body);

        ledger.transfer(newKey(), body).assertProblem(409, "DUPLICATE_REFERENCE");
        ledger.deposit(newKey(), depositBody(recipient, "10", reference)).assertProblem(409, "DUPLICATE_REFERENCE");

        assertThat(ledger.balance(sender)).isEqualTo("90.00");
    }

    @Test
    void replayDoesNotDependOnTheAccountsAnyMore() {
        String body = transferBody(sender, recipient, "10", reference);
        Response original = ledger.transfer(key, body);
        accountService.hasAccount(sender, "FROZEN");
        accountService.failsFor(recipient);
        int requestsBefore = accountService.requestsFor(sender);

        assertReplayOf(original, ledger.transfer(key, body));
        assertThat(accountService.requestsFor(sender)).isEqualTo(requestsBefore);
    }

    @Test
    void rejectedRequestCanBeRetriedWithTheSameKey() {
        String body = transferBody(sender, recipient, "150", reference);
        ledger.transfer(key, body).assertProblem(422, "INSUFFICIENT_FUNDS");
        ledger.deposit(sender, "50");

        Response retried = ledger.transfer(key, body);

        assertThat(retried.status()).isEqualTo(201);
        assertThat(retried.replayed()).isEqualTo("false");
    }

    @Test
    void lostResponseIsRecoveredByReference() {
        ledger.read("/internal/v1/ledger/postings/{id}", reference).assertProblem(404, "TRANSACTION_NOT_FOUND");
        Response original = ledger.transfer(key, transferBody(sender, recipient, "10", reference));

        Response found = ledger.read("/internal/v1/ledger/postings/{id}", reference);

        assertThat(found.status()).isEqualTo(200);
        assertThat(found.body()).isEqualTo(original.body());
    }

    @Test
    void replaySurvivesRestart() {
        Response original = ledger.transfer(key, transferBody(sender, recipient, "10", reference));

        try (ConfigurableApplicationContext restarted = restart("--payengine.outbox.enabled=false");
                WorkspaceContext.Scope workspace = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
            PostingResult replay = restarted.getBean(PostingService.class).transfer(new IdempotencyKey(key),
                    new TransferRequest(sender, recipient, new java.math.BigDecimal("10"), "USD", reference, "Rent"));

            assertThat(replay.replayed()).isTrue();
            assertThat(replay.transaction().id()).hasToString(original.id());
        }
        assertThat(database.countTransactions(reference)).isEqualTo(1);
    }

    /** This once sent the events of tests to the development broker, because it has the default address. */
    @Test
    void restartedInstanceDoesNotPublishToABrokerThatTheTestDidNotName() {
        ledger.transfer(key, transferBody(sender, recipient, "10", reference));
        int waiting = database.countEvents("published_at IS NULL");

        try (ConfigurableApplicationContext restarted = restart("--payengine.outbox.enabled=true",
                "--payengine.outbox.poll-interval=50ms", "--spring.kafka.producer.properties.max.block.ms=500")) {
            await().atMost(Duration.ofSeconds(20)).until(() -> database.countEvents("attempt_count > 0") > 0);

            assertThat(restarted.getEnvironment().getProperty("spring.kafka.bootstrap-servers"))
                    .isEqualTo("test-must-name-this-dependency.invalid:9092");
        }
        assertThat(waiting).isPositive();
        assertThat(database.countEvents("published_at IS NULL")).isEqualTo(waiting);
    }

    /** A second instance shares nothing with the first except the database. */
    private ConfigurableApplicationContext restart(String... settings) {
        List<String> arguments = new ArrayList<>(List.of("--server.port=0", "--LEDGER_DB_HOST=" + postgres.getHost(),
                "--POSTGRES_PORT=" + postgres.getMappedPort(5432), "--LEDGER_DB_PASSWORD=test",
                "--LEDGER_DB_OWNER_PASSWORD=test", "--ACCOUNT_SERVICE_URL=" + accountServer.baseUrl()));
        arguments.addAll(List.of(settings));
        return new SpringApplicationBuilder(LedgerServiceApplication.class).run(arguments.toArray(String[]::new));
    }

    private static void assertReplayOf(Response original, Response replay) {
        assertThat(original.replayed()).isEqualTo("false");
        assertThat(replay.replayed()).isEqualTo("true");
        assertThat(replay.status()).isEqualTo(original.status()).isEqualTo(201);
        assertThat(replay.body()).isEqualTo(original.body());
    }
}
