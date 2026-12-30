package com.payengine.payment.event;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Which events are stored with which changes. Publishing them is tested separately. */
@IntegrationTest
class PaymentEventsIT {

    private static final String REASON = "{\"reason\": \"Customer requested refund\"}";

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

    private final String key = newKey();

    private UUID source;

    private String request;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        request = body(source, accounts.openAccount(), "200");
    }

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void successfulPayment() {
        String id = payments.pay(key, request).id();

        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_COMPLETED");
        assertThat(database.asOwner().queryForMap("""
                SELECT topic, partition_key, status, correlation_id = (SELECT correlation_id FROM payments
                    WHERE id = aggregate_id) AS same_correlation, occurred_at = (SELECT completed_at FROM payments
                    WHERE id = aggregate_id) AS same_time, payload ->> 'amount' AS amount
                FROM outbox_events WHERE aggregate_id = ? AND aggregate_sequence = 2
                """, UUID.fromString(id)))
                .containsEntry("topic", "payengine.payment.events.v1")
                .containsEntry("partition_key", id)
                .containsEntry("status", "PENDING")
                .containsEntry("same_correlation", true)
                .containsEntry("same_time", true)
                .containsEntry("amount", "200.00");
    }

    @Test
    void eventsContainNoTextWrittenByCustomers() {
        String id = payments.pay(key, request).id();
        payments.refund(newKey(), id, REASON);

        assertThat(database.asOwner().queryForList("SELECT payload::text FROM outbox_events WHERE aggregate_id = ?",
                String.class, UUID.fromString(id))).hasSize(4).noneMatch(payload ->
                        payload.contains("Payment for services") || payload.contains("Customer requested"));
    }

    @Test
    void rejectedPayment() {
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String id = payments.pay(key, request).get("$.payment.id");

        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_REJECTED");
    }

    @Test
    void failedPayment() {
        ledger.failAlways(new Fault.Problem(503, "LEDGER_BUSY"));
        String id = payments.pay(key, request).id();
        exhaustAttempts();

        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_FAILED");
    }

    @Test
    void recoveredPaymentCompletesOnce() {
        ledger.failNext(new Fault.LostResponse());
        String id = payments.pay(key, request).id();
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION");

        exhaustAttempts();

        assertThat(database.events(id)).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_COMPLETED");
    }

    @Test
    void unprovenOutcomeIsNeverAnnouncedAsRejectedOrFailed() {
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String id = payments.pay(key, request).id();
        clock.advance(Duration.ofDays(1));
        exhaustAttempts();

        assertThat(database.events(id)).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_MANUAL_REVIEW");
    }

    @Test
    void refundIsAnnouncedWithinThePaymentsSequence() {
        String id = payments.pay(key, request).id();
        payments.refund(id).assertStatus(201, "COMPLETED");

        assertThat(database.events(id)).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_COMPLETED", "REFUND_INITIATED", "REFUND_COMPLETED");
    }

    @Test
    void rejectedRefundDoesNotCompleteThePaymentAgain() {
        String id = payments.pay(key, request).id();
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        payments.refund(id).assertProblem(422, "INSUFFICIENT_FUNDS");
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        payments.refund(id).assertStatus(201, "COMPLETED");

        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_COMPLETED",
                "REFUND_INITIATED", "REFUND_REJECTED", "REFUND_INITIATED", "REFUND_COMPLETED");
    }

    @Test
    void unprovenRefundIsNeverAnnouncedAsRejectedOrFailed() {
        String id = payments.pay(key, request).id();
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        payments.refund(id).assertStatus(202, "PENDING_CONFIRMATION");
        exhaustAttempts();

        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_COMPLETED",
                "REFUND_INITIATED", "REFUND_MANUAL_REVIEW");
    }

    @Test
    void repeatedAndSimultaneousRequestsAddNoEvents() throws Exception {
        List<Response> responses = Concurrently.run(20, i -> payments.pay(key, request));
        String id = responses.getFirst().id();
        payments.pay(key, request).assertStatus(200, "COMPLETED");
        String refundKey = newKey();
        Concurrently.run(10, i -> payments.refund(refundKey, id, REASON));

        assertThat(database.events(id)).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_COMPLETED", "REFUND_INITIATED", "REFUND_COMPLETED");
        assertThat(database.asOwner().queryForObject(
                "SELECT count(DISTINCT aggregate_id) FROM outbox_events WHERE payload ->> 'sourceAccountId' = ?",
                Integer.class, source.toString())).isEqualTo(1);
    }

    @Test
    void paymentIsNotStoredWithoutItsEvent() {
        database.failOnInsert("outbox_events", "NEW.event_type = 'PAYMENT_INITIATED'");

        payments.pay(key, request).assertProblem(500, "INTERNAL_ERROR");

        assertThat(payments.read("/api/v1/payments?accountId={id}", source).<Integer>get("$.totalElements")).isZero();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        database.stopFailing();
        payments.pay(key, request).assertStatus(201, "COMPLETED");
    }

    @Test
    void statusDoesNotChangeWithoutItsEvent() {
        database.failOnInsert("outbox_events", "NEW.event_type = 'PAYMENT_COMPLETED'");
        String id = payments.pay(key, request).assertStatus(202, "PROCESSING").id();
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED");
        database.stopFailing();

        clock.advance(recovery.leaseDuration().plusSeconds(1));
        worker.recoverDueWork();

        // The transfer had been posted, so recovery finds it and completes the payment once.
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(database.events(id)).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_COMPLETED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE outbox_events SET payload = '{}'",
            "UPDATE outbox_events SET event_type = 'PAYMENT_COMPLETED'",
            "UPDATE outbox_events SET aggregate_sequence = 100",
            "DELETE FROM outbox_events",
            "TRUNCATE outbox_events"
    })
    void serviceCannotRewriteOrDeleteEvents(String statement) {
        assertThatThrownBy(() -> database.asService().execute(statement)).hasMessageContaining("permission denied");
    }

    private void exhaustAttempts() {
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            clock.advance(recovery.maxDelay());
            worker.recoverDueWork();
        }
    }
}
