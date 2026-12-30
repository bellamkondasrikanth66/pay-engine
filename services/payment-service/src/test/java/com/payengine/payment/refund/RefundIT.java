package com.payengine.payment.refund;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.LedgerStub.Request;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class RefundIT {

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

    private String paymentId;

    private UUID transaction;

    @BeforeEach
    void completePayment() {
        payments.reset();
        paymentId = payments.pay("200").assertStatus(201, "COMPLETED").id();
        transaction = database.valueOf("ledger_transaction_id", "payments", paymentId, UUID.class);
    }

    @Test
    void refundsTheFullAmount() {
        String completedAt = payments.read("/api/v1/payments/{id}", paymentId).get("$.completedAt");

        Response refund = payments.refund(key, paymentId, REASON).assertStatus(201, "COMPLETED");

        assertThat(refund.location()).endsWith("/api/v1/refunds/" + refund.id());
        assertThat(refund.<String>get("$.refundReference")).matches("REF-[0-9A-Z]{12}");
        assertThat(refund.body()).contains("\"amount\":200.00").doesNotContainIgnoringCase("ledger");
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
        Response payment = payments.read("/api/v1/payments/{id}", paymentId).assertStatus(200, "REFUNDED");
        assertThat(payment.<String>get("$.completedAt")).isEqualTo(completedAt);
        assertThat(payments.history(paymentId)).endsWith("COMPLETED", "REFUND_PENDING", "REFUNDED");
        assertThat(payments.read("/api/v1/refunds/{id}", refund.id()).body()).isEqualTo(refund.body());
        assertThat(payments.read("/api/v1/payments/{id}/refunds", paymentId).<List<String>>get("$[*].id"))
                .containsExactly(refund.id());
    }

    @Test
    void repeatedRequestReturnsTheSameRefund() {
        Response first = payments.refund(key, paymentId, REASON);

        Response second = payments.refund(key, paymentId, REASON).assertStatus(200, "COMPLETED");

        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.replayed()).isEqualTo("true");
        payments.refund(key, paymentId, "{\"reason\": \"Another reason\"}").assertProblem(409, "IDEMPOTENCY_CONFLICT");
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
    }

    @Test
    void sameKeyForAnotherPaymentIsAConflict() {
        payments.refund(key, paymentId, REASON);
        String other = payments.pay("10").id();

        payments.refund(key, other, REASON).assertProblem(409, "IDEMPOTENCY_CONFLICT");

        assertThat(payments.status(other)).isEqualTo("COMPLETED");
    }

    @Test
    void concurrentIdenticalRequestsRefundOnce() throws Exception {
        List<Response> responses = Concurrently.run(20, i -> payments.refund(key, paymentId, REASON));

        assertThat(responses).extracting(Response::id).containsOnly(responses.getFirst().id());
        assertThat(responses).extracting(Response::replayed).containsOnlyOnce("false");
        assertThat(ledger.postingRequestsFor(transaction)).hasSize(1);
    }

    @Test
    void concurrentRequestsWithDifferentKeysRefundOnce() throws Exception {
        List<Response> responses = Concurrently.run(20, i -> payments.refund(newKey(), paymentId, REASON));

        assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() != 201).allSatisfy(response -> {
            assertThat(response.status()).isEqualTo(409);
            assertThat(response.<String>get("$.code")).isIn("REFUND_IN_PROGRESS", "ALREADY_REFUNDED");
        });
        assertThat(ledger.postingRequestsFor(transaction)).hasSize(1);
    }

    @Test
    void refusesSecondRefund() {
        payments.refund(paymentId);

        payments.refund(paymentId).assertProblem(409, "ALREADY_REFUNDED");
    }

    @Test
    void refusesRefundWhileAnotherIsUnresolved() {
        ledger.failNext(new Fault.LostResponse());
        payments.refund(paymentId).assertStatus(202, "PENDING_CONFIRMATION");
        assertThat(payments.status(paymentId)).isEqualTo("REFUND_PENDING");

        payments.refund(paymentId).assertProblem(409, "REFUND_IN_PROGRESS");
    }

    @Test
    void refusesRefundOfRejectedPayment() {
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String rejected = payments.pay("200").get("$.payment.id");

        payments.refund(rejected).assertProblem(422, "REFUND_NOT_ALLOWED");
    }

    @Test
    void refusesRefundOfUnresolvedPayment() {
        ledger.failNext(new Fault.LostResponse());
        String unresolved = payments.pay("200").assertStatus(202, "PENDING_CONFIRMATION").id();

        payments.refund(unresolved).assertProblem(409, "INVALID_PAYMENT_STATE");
    }

    @Test
    void refusesPartialRefund() {
        Response response = payments.refund(key, paymentId, "{\"reason\": \"Part of it\", \"amount\": 50}");

        response.assertProblem(400, "INVALID_PAYMENT_REQUEST");
        assertThat(response.<String>get("$.errors[0].field")).isEqualTo("amount");
        assertThat(payments.status(paymentId)).isEqualTo("COMPLETED");
        payments.refund(key, paymentId, "{\"reason\": \" \"}").assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    @Test
    void reportsUnknownResources() {
        payments.refund(UUID.randomUUID().toString()).assertProblem(404, "PAYMENT_NOT_FOUND");
        payments.read("/api/v1/payments/{id}/refunds", UUID.randomUUID()).assertProblem(404, "PAYMENT_NOT_FOUND");
        payments.read("/api/v1/refunds/{id}", UUID.randomUUID()).assertProblem(404, "REFUND_NOT_FOUND");
    }

    @Test
    void rejectedRefundKeepsThePaymentAndAllowsAnother() {
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));

        Response refused = payments.refund(key, paymentId, REASON).assertProblem(422, "INSUFFICIENT_FUNDS");

        assertThat(refused.<String>get("$.refund.status")).isEqualTo("REJECTED");
        assertThat(refused.location()).endsWith("/api/v1/refunds/" + refused.get("$.refund.id"));
        Response payment = payments.read("/api/v1/payments/{id}", paymentId).assertStatus(200, "COMPLETED");
        assertThat(payment.<String>get("$.failureCode")).isNull();
        payments.refund(key, paymentId, REASON).assertProblem(422, "INSUFFICIENT_FUNDS");

        // The recipient has money again, and the customer asks with a new key.
        payments.refund(paymentId).assertStatus(201, "COMPLETED");
        assertThat(payments.read("/api/v1/payments/{id}/refunds", paymentId).<List<String>>get("$[*].status"))
                .containsExactlyInAnyOrder("COMPLETED", "REJECTED");
        assertThat(payments.history(paymentId)).endsWith("COMPLETED", "REFUND_PENDING", "COMPLETED",
                "REFUND_PENDING", "REFUNDED");
    }

    @Test
    void refundsAPaymentWhoseAccountsWereFrozenLater() {
        UUID source = accounts.openAccount();
        UUID destination = accounts.openAccount();
        String id = payments.pay(newKey(), body(source, destination, "5")).id();
        accounts.hasAccount(source, "FROZEN", "USD");
        accounts.hasAccount(destination, "FROZEN", "USD");

        payments.refund(id).assertStatus(201, "COMPLETED");
    }

    @Test
    void lostResponseIsResolvedWithoutReversingAgain() {
        ledger.failNext(new Fault.LostResponse());
        String refundId = payments.refund(key, paymentId, REASON).assertStatus(202, "PENDING_CONFIRMATION").id();
        assertThat(payments.status(paymentId)).isEqualTo("REFUND_PENDING");

        recoverAfterRetryDelay();

        payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "COMPLETED");
        assertThat(payments.status(paymentId)).isEqualTo("REFUNDED");
        assertThat(ledger.postingRequestsFor(transaction)).hasSize(1);
        assertThat(database.attempts(paymentId)).endsWith("LEDGER_REVERSAL UNKNOWN", "LEDGER_LOOKUP SUCCEEDED");
    }

    @Test
    void lostRequestIsSentAgainWithTheSameIdentifiers() {
        ledger.failNext(new Fault.LostRequest());
        payments.refund(key, paymentId, REASON);

        recoverAfterRetryDelay();

        assertThat(payments.status(paymentId)).isEqualTo("REFUNDED");
        List<Request> requests = ledger.postingRequestsFor(transaction);
        assertThat(requests).hasSize(2);
        assertThat(requests).extracting(Request::key).containsOnly(requests.getFirst().key());
        assertThat(requests).extracting(Request::body).containsOnly(requests.getFirst().body());
    }

    @Test
    void continuesAfterCrashDirectlyAfterTheRefundWasStored() {
        database.failWhen("refunds", "NEW.status = 'PROCESSING'");
        payments.refund(key, paymentId, REASON).assertStatus(202, "INITIATED");
        database.stopFailing();
        clock.advance(recovery.leaseDuration().plusSeconds(1));

        worker.recoverDueWork();

        assertThat(payments.status(paymentId)).isEqualTo("REFUNDED");
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
    }

    @Test
    void failedRefundKeepsThePaymentIfNothingWasReversed() {
        ledger.failAlways(new Fault.Problem(503, "LEDGER_BUSY"));
        String refundId = payments.refund(key, paymentId, REASON).assertStatus(202, "RETRY_SCHEDULED").id();

        exhaustAttempts();

        payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "FAILED");
        assertThat(payments.status(paymentId)).isEqualTo("COMPLETED");
    }

    @Test
    void unresolvedRefundNeedsReview() {
        ledger.failNext(new Fault.LostResponse());
        ledger.lookupUnavailable(true);
        String refundId = payments.refund(key, paymentId, REASON).id();

        exhaustAttempts();

        payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "MANUAL_REVIEW");
        assertThat(payments.status(paymentId)).isEqualTo("MANUAL_REVIEW");
        payments.refund(paymentId).assertProblem(409, "INVALID_PAYMENT_STATE");
    }

    @Test
    void refusalNeverOverrulesAnEarlierUnansweredRequest() {
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String refundId = payments.refund(key, paymentId, REASON).assertStatus(202, "PENDING_CONFIRMATION").id();

        clock.advance(Duration.ofDays(1));
        exhaustAttempts();

        assertThat(payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "MANUAL_REVIEW")
                .<String>get("$.failureCode")).isEqualTo("LEDGER_OUTCOME_UNKNOWN");
        // Never back to COMPLETED, which would allow a second refund.
        assertThat(payments.history(paymentId)).endsWith("COMPLETED", "REFUND_PENDING", "MANUAL_REVIEW");
        payments.refund(paymentId).assertProblem(409, "INVALID_PAYMENT_STATE");
    }

    @Test
    void reversalThatArrivesHoursLateIsStillRecognised() {
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String refundId = payments.refund(key, paymentId, REASON).id();
        clock.advance(Duration.ofHours(6));
        worker.recoverDueWork();
        payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "PENDING_CONFIRMATION");

        ledger.commitLate(ledger.postingRequestsFor(transaction).getFirst());
        recoverAfterRetryDelay();

        payments.read("/api/v1/refunds/{id}", refundId).assertStatus(200, "COMPLETED");
        assertThat(payments.status(paymentId)).isEqualTo("REFUNDED");
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
    }

    @Test
    void reversalMadeByAnotherCallerNeedsReview() {
        ledger.failNext(new Fault.Problem(409, "ALREADY_REVERSED"));

        payments.refund(key, paymentId, REASON).assertStatus(202, "MANUAL_REVIEW");
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }

    private void exhaustAttempts() {
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            assertThat(payments.status(paymentId)).isEqualTo("REFUND_PENDING");
            recoverAfterRetryDelay();
        }
    }
}
