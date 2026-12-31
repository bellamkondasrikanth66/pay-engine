package com.payengine.payment.recovery;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.payengine.payment.PaymentServiceApplication;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Starts a second, complete instance of the service on the same database. It shares no
 * memory with the first one, so it knows only what was stored.
 */
@IntegrationTest
class RestartIT {

    private static final String REFUND = "{\"reason\": \"Mistake\"}";

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private MutableClock clock;

    @Autowired
    private Environment environment;

    private final String key = newKey();

    private String request;

    private UUID source;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        request = body(source, accounts.openAccount(), "200");
    }

    @Test
    void anotherInstanceReplaysTheSamePayment() {
        Response first = payments.pay(key, request);

        try (ConfigurableApplicationContext instance = startInstance(false)) {
            ResponseEntity<String> second = post(instance, "/api/v1/payments", key, request);

            assertThat(second.getStatusCode().value()).isEqualTo(200);
            assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
            assertThat(second.getBody()).isEqualTo(first.body());
            assertThat(instance.getEnvironment().getProperty("spring.kafka.bootstrap-servers"))
                    .as("the instance names no broker").startsWith("test-must-name-this-dependency.invalid");
        }
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }

    @Test
    void anotherInstanceFinishesAnInterruptedPaymentOnItsOwn() {
        database.failWhen("payments", "NEW.status = 'COMPLETED'");
        String id = payments.pay(key, request).assertStatus(202, "PROCESSING").id();
        database.stopFailing();
        clock.advance(recovery.leaseDuration().plusSeconds(1));

        // Nothing calls the worker here. The instance's own schedule does.
        try (ConfigurableApplicationContext instance = startInstance(true)) {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(
                    () -> assertThat(payments.status(id)).isEqualTo("COMPLETED"));
            assertThat(post(instance, "/api/v1/payments", key, request).getStatusCode().value()).isEqualTo(200);
        }
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void anotherInstanceFinishesAndReplaysAnInterruptedRefund() {
        String paymentId = payments.pay(newKey(), request).id();
        UUID transaction = database.valueOf("ledger_transaction_id", "payments", paymentId, UUID.class);
        ledger.failNext(new Fault.LostResponse());
        String refundId = payments.refund(key, paymentId, REFUND).assertStatus(202, "PENDING_CONFIRMATION").id();
        clock.advance(recovery.maxDelay());

        try (ConfigurableApplicationContext instance = startInstance(true)) {
            await().atMost(Duration.ofSeconds(30)).untilAsserted(
                    () -> assertThat(payments.status(paymentId)).isEqualTo("REFUNDED"));
            ResponseEntity<String> replay =
                    post(instance, "/api/v1/payments/" + paymentId + "/refund", key, REFUND);
            assertThat(replay.getStatusCode().value()).isEqualTo(200);
            assertThat(JsonPath.<String>read(replay.getBody(), "$.id")).isEqualTo(refundId);
        }
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
    }

    private ConfigurableApplicationContext startInstance(boolean recoveryEnabled) {
        SpringApplicationBuilder application = new SpringApplicationBuilder(PaymentServiceApplication.class)
                .initializers(context -> ((GenericApplicationContext) context).registerBean("testClock",
                        Clock.class, () -> clock, definition -> definition.setPrimary(true)));
        // Passed as arguments, because environment variables would override anything weaker. The
        // instance could then use the development database instead of the test's container.
        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=0", "--payengine.recovery.poll-interval=100ms",
                "--payengine.recovery.enabled=" + recoveryEnabled, "--payengine.outbox.enabled=false"));
        for (String name : new String[] {"PAYMENT_DB_HOST", "POSTGRES_PORT", "PAYMENT_DB_PASSWORD",
                "PAYMENT_DB_OWNER_PASSWORD", "ACCOUNT_SERVICE_URL", "LEDGER_SERVICE_URL", "FRAUD_SERVICE_URL"}) {
            arguments.add("--" + name + "=" + environment.getRequiredProperty(name));
        }
        return application.run(arguments.toArray(String[]::new));
    }

    private static ResponseEntity<String> post(ConfigurableApplicationContext instance, String path, String key,
            String body) {
        return RestClient.create("http://localhost:" + instance.getEnvironment().getProperty("local.server.port"))
                .post().uri(path).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().toEntity(String.class);
    }
}
