package com.payengine.account.wallet;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.jayway.jsonpath.JsonPath;
import com.payengine.account.IntegrationTest;
import com.payengine.account.customer.Customer;
import com.payengine.account.customer.CustomerRepository;
import com.payengine.observability.Measurements;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class WalletProvisioningIT {

    private static final String WALLETS = "/internal/v1/ledger/accounts";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CustomerRepository customers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private WireMockServer ledger;

    @Autowired
    private WalletRequests requests;

    @Autowired
    private LedgerClient client;

    @Autowired
    private WalletProvisioner provisioner;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private Measurements measurements;

    static Stream<ResponseDefinitionBuilder> answersThatConfirmNothing() {
        return Stream.of(
                aResponse().withStatus(503),
                aResponse().withStatus(500),
                aResponse().withStatus(404),
                aResponse().withStatus(302).withHeader("Location", "/elsewhere"),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                aResponse().withStatus(201),
                okJson("not json"),
                okJson("{\"accountId\": \"" + UUID.randomUUID() + "\"}"));
    }

    @BeforeEach
    void forgetOtherTests() {
        ledger.resetAll();
        // Accounts of other tests in the same database are waiting for a wallet as well.
        jdbc.update("DELETE FROM wallet_requests");
    }

    @Test
    void opensOneEmptyWalletForNewAccount() throws Exception {
        UUID account = openAccount("order-4711");
        assertThat(row(account)).containsEntry("attempt_count", 0).containsEntry("completed_at", null);
        ledgerAnswers(account, aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                .withBody(wallet(account)));

        provisioner.provisionDueWallets();
        provisioner.provisionDueWallets();

        assertThat(row(account)).containsEntry("attempt_count", 1).containsEntry("next_attempt_at", null);
        assertThat(row(account).get("completed_at")).isNotNull();
        // One request, and it is the only one: nothing else, such as a deposit, reaches the ledger.
        assertThat(ledger.getAllServeEvents()).hasSize(1);
        ledger.verify(postRequestedFor(urlEqualTo(WALLETS))
                .withRequestBody(equalToJson("{\"accountId\": \"" + account + "\"}"))
                .withHeader("X-Correlation-Id", equalTo("order-4711")));
    }

    /** Otherwise the account of a visitor who leaves too early would have no wallet for its records. */
    @Test
    void opensTheWalletOfAWorkspaceThatEndedMeanwhile() throws Exception {
        UUID workspace = UUID.randomUUID();
        workspaces.register(workspace);
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            UUID account = accountIn(workspace);
            workspaces.retire(workspace);
            assertThat(workspaces.purge(workspace)).as("removed with an open request").isFalse();
            ledgerAnswers(account, aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                    .withBody(wallet(account)));

            provisioner.provisionDueWallets();
            provisioner.provisionDueWallets();

            assertThat(row(account).get("completed_at")).isNotNull();
            assertThat(ledger.getAllServeEvents()).hasSize(1);
            ledger.verify(postRequestedFor(urlEqualTo(WALLETS))
                    .withHeader("X-Workspace-Id", equalTo(workspace.toString())));
            assertThat(workspaces.purge(workspace)).isTrue();
        }
    }

    @ParameterizedTest
    @MethodSource("answersThatConfirmNothing")
    void triesAgainUntilTheLedgerConfirms(ResponseDefinitionBuilder failure) throws Exception {
        UUID account = openAccount("test");
        ledgerAnswers(account, failure);

        Instant before = Instant.now();
        provisioner.provisionDueWallets();

        assertThat(row(account)).containsEntry("attempt_count", 1).containsEntry("completed_at", null);
        assertThat(row(account).get("last_error")).isNotNull();
        assertThat(nextAttempt(account)).isAfter(before);

        // It is not due yet, so nothing is sent.
        ledger.resetRequests();
        provisioner.provisionDueWallets();
        assertThat(ledger.getAllServeEvents()).isEmpty();

        makeDue(account);
        ledgerAnswers(account, okJson(wallet(account)));
        provisioner.provisionDueWallets();

        assertThat(row(account)).containsEntry("attempt_count", 2).containsEntry("last_error", null);
        assertThat(row(account).get("completed_at")).isNotNull();
    }

    @Test
    void accountIsUsableWhileTheLedgerIsUnavailable() throws Exception {
        UUID account = openAccount("test");
        ledgerAnswers(account, aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
        provisioner.provisionDueWallets();

        mvc.perform(get("/api/v1/accounts/{id}", account)).andExpect(status().isOk());
    }

    @Test
    void oneFailureDoesNotHoldUpOtherAccounts() throws Exception {
        UUID first = openAccount("test");
        UUID second = openAccount("test");
        ledgerAnswers(first, aResponse().withStatus(500));
        ledgerAnswers(second, okJson(wallet(second)));

        provisioner.provisionDueWallets();

        assertThat(row(first).get("completed_at")).isNull();
        assertThat(row(second).get("completed_at")).isNotNull();
    }

    @Test
    void instanceThatStoppedDoesNotLoseTheRequest() throws Exception {
        UUID account = openAccount("test");
        WalletRequest abandoned = requests.claimNext().orElseThrow();
        assertThat(requests.claimNext()).as("leased").isEmpty();

        makeDue(account);
        WalletRequest repeated = requests.claimNext().orElseThrow();
        assertThat(repeated.accountId()).isEqualTo(account);
        assertThat(repeated.attempt()).isEqualTo(2);

        // The first one reports a failure late and must not change the schedule of the second.
        Instant leaseEnd = nextAttempt(account);
        requests.retryAfter(abandoned, Duration.ZERO, "LATE");
        assertThat(nextAttempt(account)).isEqualTo(leaseEnd);
        assertThat(row(account)).containsEntry("last_error", null);

        // Late success is still success, and a failure after it changes nothing.
        requests.complete(abandoned);
        requests.retryAfter(repeated, Duration.ZERO, "LATE");
        assertThat(row(account).get("completed_at")).isNotNull();
        assertThat(row(account)).containsEntry("last_error", null);
    }

    @Test
    void severalInstancesShareTheWork() throws Exception {
        for (int i = 0; i < 12; i++) {
            UUID account = openAccount("test");
            ledgerAnswers(account, okJson(wallet(account)));
        }
        Callable<Void> instance = () -> {
            provisioner.provisionDueWallets();
            return null;
        };
        try (ExecutorService instances = Executors.newFixedThreadPool(4)) {
            for (Future<Void> done : instances.invokeAll(List.of(instance, instance, instance, instance))) {
                done.get();
            }
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM wallet_requests WHERE completed_at IS NULL", Long.class))
                .isZero();
        assertThat(ledger.getAllServeEvents()).as("each wallet is requested once").hasSize(12);
    }

    @Test
    void accountIsNotCreatedIfItsWalletCannotBeRequested() throws Exception {
        UUID customer = customers.save(new Customer("Ada", "Lopez", UUID.randomUUID() + "@example.com")).getId();
        long before = count("accounts");
        long counted = measurements.count("payengine.accounts.created");
        jdbc.execute("ALTER TABLE wallet_requests ADD CONSTRAINT ck_test CHECK (false)");
        try {
            mvc.perform(MockMvcRequestBuilders.post("/api/v1/accounts")
                            .contentType(MediaType.APPLICATION_JSON).content(request(customer)))
                    .andExpect(status().isInternalServerError());
        }
        finally {
            jdbc.execute("ALTER TABLE wallet_requests DROP CONSTRAINT ck_test");
        }

        assertThat(count("accounts")).isEqualTo(before);
        assertThat(measurements.count("payengine.accounts.created")).isEqualTo(counted);
    }

    @Test
    void measuresWhatIsWaitingAndEveryAttempt() throws Exception {
        long created = measurements.count("payengine.accounts.created");
        long opened = measurements.count("payengine.wallets.attempts", "outcome", "OPENED");
        long postponed = measurements.count("payengine.wallets.attempts", "outcome", "POSTPONED");
        assertThat(measurements.gauge("payengine.wallets.pending")).isZero();
        assertThat(measurements.gauge("payengine.wallets.pending.age")).isZero();

        UUID account = openAccount("test");
        ledgerAnswers(account, aResponse().withStatus(503));
        provisioner.provisionDueWallets();
        jdbc.update("UPDATE wallet_requests SET requested_at = requested_at - interval '1 minute'");

        assertThat(measurements.count("payengine.accounts.created")).isEqualTo(created + 1);
        assertThat(measurements.count("payengine.wallets.attempts", "outcome", "POSTPONED")).isEqualTo(postponed + 1);
        assertThat(measurements.gauge("payengine.wallets.pending")).isEqualTo(1);
        assertThat(measurements.gauge("payengine.wallets.pending.age")).isBetween(60.0, 120.0);

        makeDue(account);
        ledgerAnswers(account, okJson(wallet(account)));
        provisioner.provisionDueWallets();

        assertThat(measurements.count("payengine.wallets.attempts", "outcome", "OPENED")).isEqualTo(opened + 1);
        assertThat(measurements.gauge("payengine.wallets.pending")).isZero();
    }

    @Test
    void walletIsOnlyRequestedTogetherWithItsAccount() {
        assertThatThrownBy(() -> requests.add(UUID.randomUUID())).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void neverCallsTheLedgerInsideTransaction() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> client.openWallet(UUID.randomUUID())))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(ledger.getAllServeEvents()).isEmpty();
    }

    private UUID openAccount(String correlationId) throws Exception {
        String email = "wallet." + UUID.randomUUID() + "@example.com";
        UUID customer = customers.save(new Customer("Ada", "Lopez", email)).getId();
        String account = mvc.perform(MockMvcRequestBuilders
                        .post("/api/v1/accounts")
                        .header("X-Correlation-Id", correlationId)
                        .contentType(MediaType.APPLICATION_JSON).content(request(customer)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(account, "$.id"));
    }

    private UUID accountIn(UUID workspace) throws Exception {
        UUID customer = customers.save(new Customer("Ada", "Lopez", "ada@example.com")).getId();
        String gateway = "api-gateway:test-only-0123456789-API_GATEWAY_SERVICE_SECRET";
        String account = mvc.perform(MockMvcRequestBuilders.post("/api/v1/accounts")
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(gateway.getBytes()))
                        .header("X-Workspace-Id", workspace)
                        .contentType(MediaType.APPLICATION_JSON).content(request(customer)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(account, "$.id"));
    }

    private static String request(UUID customer) {
        return "{\"customerId\": \"" + customer + "\", \"accountType\": \"CHECKING\", \"currency\": \"USD\"}";
    }

    private static String wallet(UUID account) {
        return "{\"accountId\": \"" + account + "\", \"currency\": \"USD\", \"createdAt\": \"2026-12-31T00:00:00Z\"}";
    }

    private void ledgerAnswers(UUID account, ResponseDefinitionBuilder response) {
        ledger.stubFor(post(urlEqualTo(WALLETS))
                .withRequestBody(equalToJson("{\"accountId\": \"" + account + "\"}")).willReturn(response));
    }

    private Map<String, Object> row(UUID account) {
        return jdbc.queryForMap("SELECT * FROM wallet_requests WHERE account_id = ?", account);
    }

    private Instant nextAttempt(UUID account) {
        return ((Timestamp) row(account).get("next_attempt_at")).toInstant();
    }

    private void makeDue(UUID account) {
        jdbc.update("UPDATE wallet_requests SET next_attempt_at = now() - interval '1 second' WHERE account_id = ?",
                account);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
