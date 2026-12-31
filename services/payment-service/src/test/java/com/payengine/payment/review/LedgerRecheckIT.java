package com.payengine.payment.review;

import java.util.List;
import java.util.UUID;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

/** An open outcome is settled by the ledger's own record and by nothing else. */
@IntegrationTest
class LedgerRecheckIT {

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

    private UUID source;

    @BeforeEach
    void openAccount() {
        payments.reset();
        source = accounts.openAccount();
    }

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void matchingTransferCompletesThePayment() {
        String id = payWithUnknownOutcome(new Fault.LostResponse());
        int requests = ledger.postingRequestsFor(source).size();

        Response response = payments.review(id, "recheck-ledger");

        assertThat(response.<String>get("$.action.outcome")).isEqualTo("CONFIRMED");
        assertThat(response.<String>get("$.review.status")).isEqualTo("COMPLETED");
        assertThat(response.<String>get("$.review.reasonCode")).isNull();
        assertThat(response.<String>get("$.action.ledgerTransactionId"))
                .isEqualTo(database.valueOf("ledger_transaction_id", "payments", id, String.class));
        assertThat(ledger.postingRequestsFor(source)).hasSize(requests);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(payments.history(id)).endsWith("PENDING_CONFIRMATION", "MANUAL_REVIEW", "COMPLETED");
        assertThat(database.events(id)).endsWith("PAYMENT_MANUAL_REVIEW", "PAYMENT_COMPLETED");
        assertThat(database.attempts(id)).endsWith("LEDGER_LOOKUP SUCCEEDED");
        payments.refund(id).assertStatus(201, "COMPLETED");
    }

    @Test
    void transferWithOtherDetailsSettlesNothing() {
        ledger.failNext(new Fault.WrongAmount("999.00"));
        String id = pay().assertStatus(202, "MANUAL_REVIEW").id();

        Response response = payments.review(id, "recheck-ledger");

        assertThat(response.<String>get("$.action.outcome")).isEqualTo("MISMATCH");
        assertThat(response.<String>get("$.action.ledgerTransactionId")).isNotNull();
        assertThat(response.<String>get("$.review.status")).isEqualTo("MANUAL_REVIEW");
        assertThat(database.valueOf("ledger_transaction_id", "payments", id, String.class)).isNull();
    }

    @Test
    void unavailableLedgerSettlesNothing() {
        String id = payWithUnknownOutcome(new Fault.LostResponse());
        ledger.lookupUnavailable(true);

        Response response = payments.review(id, "recheck-ledger");

        assertThat(response.<String>get("$.action.outcome")).isEqualTo("UNAVAILABLE");
        assertThat(response.<String>get("$.review.status")).isEqualTo("MANUAL_REVIEW");
    }

    /** The request is committed after the first check, which is why that check proved nothing. */
    @Test
    void missingTransferIsNotAFailureAndCanStillArrive() {
        String id = payWithUnknownOutcome(new Fault.LostRequest());

        Response missing = payments.review(id, "recheck-ledger");

        assertThat(missing.<String>get("$.action.outcome")).isEqualTo("NOT_FOUND");
        assertThat(missing.<String>get("$.review.status")).isEqualTo("MANUAL_REVIEW");
        assertThat(missing.<List<String>>get("$.review.allowedActions")).containsExactly("RECHECK_LEDGER");
        int requests = ledger.postingRequestsFor(source).size();

        ledger.commitLate(ledger.postingRequestsFor(source).getFirst());
        Response found = payments.review(id, "recheck-ledger");

        assertThat(found.<String>get("$.action.outcome")).isEqualTo("CONFIRMED");
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(requests);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(payments.readReview("/{id}", id).<List<String>>get("$.actions[*].outcome"))
                .containsExactly("NOT_FOUND", "CONFIRMED");
    }

    @Test
    void matchingReversalCompletesTheRefund() {
        String id = pay().id();
        String refund = refundWithUnknownOutcome(id, new Fault.LostResponse());
        Response waiting = payments.readReview("/{id}", id);
        assertThat(waiting.<String>get("$.review.category")).isEqualTo("REFUND_OUTCOME");
        assertThat(waiting.<String>get("$.review.refundId")).isEqualTo(refund);

        // The transfer itself is not in question, so a check of the payment has nothing to settle.
        payments.review(id, "recheck-ledger").assertProblem(409, "REVIEW_NOT_PENDING");
        Response response = payments.review("refunds/" + refund, "recheck-ledger");

        assertThat(response.<String>get("$.action.outcome")).isEqualTo("CONFIRMED");
        assertThat(response.<String>get("$.review.status")).isEqualTo("REFUNDED");
        assertThat(payments.read("/api/v1/refunds/{id}", refund).assertStatus(200, "COMPLETED")
                .<String>get("$.failureCode")).isNull();
        assertThat(payments.read("/api/v1/payments/{id}", id).<String>get("$.failureCode")).isNull();
        assertThat(ledger.reversalsOf(database.valueOf("ledger_transaction_id", "payments", id, UUID.class)))
                .isEqualTo(1);
        assertThat(database.events(id)).endsWith("REFUND_MANUAL_REVIEW", "REFUND_COMPLETED");
    }

    @Test
    void missingOrDifferentReversalLeavesTheRefundOpen() {
        String missing = refundWithUnknownOutcome(pay().id(), new Fault.LostRequest());
        ledger.failNext(new Fault.WrongAmount("1.00"));
        String paid = pay().id();
        assertThat(paid).isNotNull();
        String complete = pay().id();
        ledger.failNext(new Fault.WrongAmount("1.00"));
        String different = payments.refund(complete).assertStatus(202, "MANUAL_REVIEW").id();

        assertThat(payments.review("refunds/" + missing, "recheck-ledger").<String>get("$.action.outcome"))
                .isEqualTo("NOT_FOUND");
        assertThat(payments.review("refunds/" + different, "recheck-ledger").<String>get("$.action.outcome"))
                .isEqualTo("MISMATCH");

        for (String refund : List.of(missing, different)) {
            payments.read("/api/v1/refunds/{id}", refund).assertStatus(200, "MANUAL_REVIEW");
        }
    }

    @Test
    void simultaneousChecksCompleteThePaymentOnce() throws Exception {
        String id = payWithUnknownOutcome(new Fault.LostResponse());

        List<Response> responses = Concurrently.run(8, i -> payments.review(id, "recheck-ledger"));

        assertThat(responses).extracting(Response::status).containsOnlyOnce(200).contains(409);
        assertThat(database.events(id)).containsOnlyOnce("PAYMENT_COMPLETED");
    }

    @Test
    void settledPaymentHasNothingToCheck() {
        String id = pay().id();

        payments.review(id, "recheck-ledger").assertProblem(409, "REVIEW_NOT_PENDING");
        payments.review(UUID.randomUUID().toString(), "recheck-ledger").assertProblem(404, "PAYMENT_NOT_FOUND");
        payments.review("refunds/" + UUID.randomUUID(), "recheck-ledger").assertProblem(404, "REFUND_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"complete", "confirm", "fail", "force-complete", "resolve", "reverse"})
    void nobodyCanDeclareAnOutcome(String action) {
        String id = payWithUnknownOutcome(new Fault.LostRequest());

        // There is no such function, so the operator's credentials mean nothing here.
        payments.review(id, action).assertProblem(401, "AUTHENTICATION_REQUIRED");
        payments.review(id, "approve").assertProblem(409, "REVIEW_NOT_PENDING");
        payments.review(id, "reject").assertProblem(409, "REVIEW_NOT_PENDING");

        assertThat(payments.status(id)).isEqualTo("MANUAL_REVIEW");
    }

    private Response pay() {
        return payments.pay(newKey(), body(source, accounts.openAccount(), "200"));
    }

    private String payWithUnknownOutcome(Fault fault) {
        ledger.failNext(fault);
        ledger.lookupUnavailable(true);
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        exhaustAttempts();
        assertThat(payments.status(id)).isEqualTo("MANUAL_REVIEW");
        return id;
    }

    private String refundWithUnknownOutcome(String paymentId, Fault fault) {
        ledger.failNext(fault);
        ledger.lookupUnavailable(true);
        String id = payments.refund(paymentId).assertStatus(202, "PENDING_CONFIRMATION").id();
        exhaustAttempts();
        assertThat(payments.status(paymentId)).isEqualTo("MANUAL_REVIEW");
        return id;
    }

    private void exhaustAttempts() {
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            clock.advance(recovery.maxDelay());
            worker.recoverDueWork();
        }
        ledger.lookupUnavailable(false);
    }
}
