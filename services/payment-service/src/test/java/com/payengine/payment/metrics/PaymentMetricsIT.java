package com.payengine.payment.metrics;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import com.payengine.observability.Measurements;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** A payment is one payment, however many requests, attempts and workers it takes. */
@IntegrationTest
class PaymentMetricsIT {

    private static final String CHANGES = "payengine.payments.status.changes";

    private static final String DURATION = "payengine.payments.duration";

    private static final String REPLAYS = "payengine.idempotency.replays";

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private MutableClock clock;

    @Autowired
    private Measurements measurements;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private DataSource connections;

    private UUID source;

    private UUID destination;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void theDatabaseTellsWhoWaitsForALock() throws Exception {
        double committed = measurements.gauge("payengine.database.committed");
        assertThat(committed).isPositive();
        assertThat(measurements.gauge("payengine.database.size")).isGreaterThan(1_000_000);
        assertThat(measurements.gauge("payengine.database.lock.waits")).isZero();

        try (Connection holder = connections.getConnection(); Connection waiting = connections.getConnection()) {
            lock(holder);
            CompletableFuture<Void> second = CompletableFuture.runAsync(() -> lock(waiting));
            await().untilAsserted(() ->
                    assertThat(measurements.gauge("payengine.database.lock.waits")).isEqualTo(1));
            holder.createStatement().execute("SELECT pg_advisory_unlock(4711)");
            second.get(10, TimeUnit.SECONDS);
            waiting.createStatement().execute("SELECT pg_advisory_unlock(4711)");
        }
    }

    private static void lock(Connection connection) {
        try {
            connection.createStatement().execute("SELECT pg_advisory_lock(4711)");
        }
        catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void simultaneousAndRepeatedRequestsAreOnePayment() throws Exception {
        long initiated = measurements.count(CHANGES, "status", "INITIATED");
        long completed = measurements.timed(DURATION, "status", "COMPLETED", "path", "DIRECT");
        long replays = measurements.count(REPLAYS, "operation", "PAYMENT");
        String key = newKey();
        String body = body(source, destination, "10.00");

        List<Response> responses = Concurrently.run(6, i -> payments.pay(key, body));
        payments.pay(key, body).assertStatus(200, "COMPLETED");

        assertThat(responses).extracting(Response::id).containsOnly(responses.getFirst().id());
        assertThat(measurements.count(CHANGES, "status", "INITIATED")).isEqualTo(initiated + 1);
        assertThat(measurements.timed(DURATION, "status", "COMPLETED", "path", "DIRECT")).isEqualTo(completed + 1);
        assertThat(measurements.count(REPLAYS, "operation", "PAYMENT")).isEqualTo(replays + 6);
    }

    @Test
    void recoveredPaymentIsCountedOnceAndAsRecovered() {
        long attempts = measurements.count("payengine.recovery.attempts", "type", "PAYMENT");
        long finished = measurements.timed(DURATION);
        long recovered = measurements.timed(DURATION, "status", "COMPLETED", "path", "RECOVERED");
        double waiting = unresolved("AUTOMATIC");
        ledger.failNext(new Fault.LostResponse());

        payments.pay(newKey(), body(source, destination, "10.00")).assertStatus(202, "PENDING_CONFIRMATION");

        assertThat(measurements.timed(DURATION)).as("not finished yet").isEqualTo(finished);
        assertThat(unresolved("AUTOMATIC")).isEqualTo(waiting + 1);
        ledger.lookupUnavailable(true);
        recoverAfterRetryDelay();
        assertThat(measurements.gauge("payengine.recovery.unresolved.oldest.age", "type", "PAYMENT", "state",
                "AUTOMATIC")).isGreaterThanOrEqualTo(recovery.maxDelay().toSeconds());
        ledger.lookupUnavailable(false);
        recoverAfterRetryDelay();

        assertThat(measurements.count("payengine.recovery.attempts", "type", "PAYMENT")).isEqualTo(attempts + 2);
        assertThat(measurements.timed(DURATION, "status", "COMPLETED", "path", "RECOVERED"))
                .isEqualTo(recovered + 1);
        assertThat(measurements.timed(DURATION)).isEqualTo(finished + 1);
    }

    @Test
    void changeThatWasRolledBackIsNotCounted() {
        long completed = measurements.count(CHANGES, "status", "COMPLETED");
        database.failWhen("payments", "NEW.status = 'COMPLETED'");

        payments.pay(newKey(), body(source, destination, "10.00"));

        assertThat(ledger.transfersFrom(source)).as("the money has moved").isEqualTo(1);
        assertThat(measurements.count(CHANGES, "status", "COMPLETED")).as("but the payment does not know it")
                .isEqualTo(completed);
    }

    @Test
    void refundsAndConflictsHaveTheirOwnMeasurements() {
        long refunds = measurements.timed("payengine.refunds.duration", "status", "COMPLETED");
        long conflicts = measurements.count("payengine.payments.requests.refused", "code", "IDEMPOTENCY_CONFLICT");
        String key = newKey();
        String id = payments.pay(key, body(source, destination, "10.00")).assertStatus(201, "COMPLETED").id();
        long payment = measurements.timed(DURATION);

        payments.refund(id).assertStatus(201, "COMPLETED");
        payments.pay(key, body(source, destination, "11.00")).assertProblem(409, "IDEMPOTENCY_CONFLICT");

        assertThat(measurements.timed("payengine.refunds.duration", "status", "COMPLETED")).isEqualTo(refunds + 1);
        assertThat(measurements.timed(DURATION)).as("a refund is not another payment").isEqualTo(payment);
        assertThat(measurements.count("payengine.payments.requests.refused", "code", "IDEMPOTENCY_CONFLICT"))
                .isEqualTo(conflicts + 1);
    }

    /** Otherwise every payment would create a time series of its own, and the metrics would contain records. */
    @Test
    void labelsNeverNameAPaymentOrAnybodyElse() {
        String key = newKey();
        Response payment = payments.pay(key, body(source, destination, "12.34")).assertStatus(201, "COMPLETED");
        payments.read("/api/v1/payments/{id}", payment.id());
        payments.read("/api/v1/payments/{id}", UUID.randomUUID());
        payments.read("/api/v1/invented/" + payment.id());

        String scraped = payments.perform(get("/actuator/prometheus")).body();
        assertThat(scraped).contains("payengine_payments_duration_seconds_bucket")
                .doesNotContain(payment.id(), payment.get("$.paymentReference"), key, source.toString(), destination.toString(),
                        "12.34", payment.correlationId(), "invented");
        for (Meter meter : registry.getMeters()) {
            assertThat(meter.getId().getTags()).extracting(Tag::getValue)
                    .noneMatch(value -> value.matches(".*[0-9a-f]{8}-[0-9a-f]{4}-.*|.*@.*"));
        }
        long series = scraped.lines().filter(line -> !line.startsWith("#")).count();
        assertThat(series).as("time series of one service").isLessThan(2_500);
    }

    private double unresolved(String state) {
        return measurements.gauge("payengine.recovery.unresolved", "type", "PAYMENT", "state", state);
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }
}
