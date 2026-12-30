package com.payengine.payment.review;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.FraudServiceStub;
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
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

/** An operator can let a held payment continue, but never decides whether money moves. */
@IntegrationTest
class FraudReviewIT {

    private static final FraudServiceStub.Fault FRAUD_SERVICE_DOWN =
            new FraudServiceStub.Fault.Problem(503, "SERVICE_DOWN");

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private FraudServiceStub fraud;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private ReviewProperties review;

    @Autowired
    private MutableClock clock;

    private final String key = newKey();

    private UUID source;

    private String request;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        request = body(source, accounts.openAccount(), "6000");
    }

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void approvedPaymentIsSentOnceWithItsOriginalIdentifiers() {
        String id = holdForReview();
        String reference = database.valueOf("ledger_reference_id", "payments", id, String.class);
        String ledgerKey = database.valueOf("ledger_idempotency_key", "payments", id, String.class);

        Response response = payments.review(id, "approve");

        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.<String>get("$.action.outcome")).isEqualTo("ACCEPTED");
        assertThat(response.<String>get("$.action.operator")).isEqualTo("test-operator");
        assertThat(response.<String>get("$.review.status")).isEqualTo("COMPLETED");
        assertThat(response.<String>get("$.review.category")).isNull();
        assertThat(ledger.postingRequestsFor(source)).singleElement().satisfies(sent -> {
            assertThat(sent.referenceId()).isEqualTo(reference);
            assertThat(sent.key()).isEqualTo(ledgerKey);
            assertThat(sent.body()).contains("6000");
        });
        assertThat(payments.history(id)).containsExactly("INITIATED", "VALIDATING", "FRAUD_REVIEW", "VALIDATING",
                "PROCESSING", "COMPLETED");
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_FRAUD_REVIEW",
                "PAYMENT_REVIEW_APPROVED", "PAYMENT_COMPLETED");
        payments.pay(key, request).assertStatus(200, "COMPLETED");
    }

    @Test
    void approvalDoesNotChangeTheOriginalAssessment() {
        String id = holdForReview();
        Response before = payments.readReview("/{id}", id);
        assertThat(before.<String>get("$.review.category")).isEqualTo("FRAUD_DECISION");
        assertThat(before.<List<String>>get("$.review.allowedActions")).containsExactly("APPROVE", "REJECT");

        payments.review(id, "approve");

        Response after = payments.readReview("/{id}", id);
        assertThat(after.<Object>get("$.review.assessment")).isEqualTo(before.get("$.review.assessment"));
        assertThat(after.<String>get("$.review.assessment.decision")).isEqualTo("REVIEW");
        assertThat(after.<Integer>get("$.review.assessment.riskScore")).isEqualTo(50);
        assertThat(after.<String>get("$.approvals[0].assessmentId"))
                .isEqualTo(before.get("$.review.assessment.id"));
        assertThat(after.<String>get("$.actions[0].reason")).isEqualTo("Checked by phone");
        assertThat(fraud.requestsFor(source)).hasSize(1);
    }

    @Test
    void customersDoNotLearnWhoDecidedOrWhy() {
        String id = holdForReview();
        payments.review(id, "approve");

        assertThat(payments.read("/api/v1/payments/{id}", id).body()
                + payments.read("/api/v1/payments/{id}/history", id).body()
                + database.asOwner().queryForList("SELECT payload::text FROM outbox_events WHERE aggregate_id = ?",
                        String.class, UUID.fromString(id)))
                .doesNotContain("test-operator", "Checked by phone").doesNotContainIgnoringCase("assessment");
    }

    @Test
    void rejectedPaymentIsNeverSent() {
        String id = holdForReview();

        Response response = payments.review(id, "reject");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<String>get("$.review.status")).isEqualTo("REJECTED");
        assertThat(response.<String>get("$.review.reasonCode")).isEqualTo("REVIEW_REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_FRAUD_REVIEW",
                "PAYMENT_REVIEW_REJECTED", "PAYMENT_REJECTED");
        payments.pay(key, request).assertProblem(422, "REVIEW_REJECTED");
        payments.refund(id).assertProblem(422, "REFUND_NOT_ALLOWED");
        payments.review(id, "approve").assertProblem(409, "REVIEW_NOT_PENDING");
        recover(Duration.ofDays(1));
        assertThat(payments.status(id)).isEqualTo("REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @Test
    void blockedPaymentCannotBeApproved() {
        fraud.decide(FraudDecision.BLOCK);
        String id = payments.pay(key, request).get("$.payment.id");

        payments.review(id, "approve").assertProblem(409, "APPROVAL_NOT_ALLOWED");

        assertThat(payments.status(id)).isEqualTo("REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(payments.readReview("/{id}", id).<List<String>>get("$.actions[*].refusalCode"))
                .containsExactly("APPROVAL_NOT_ALLOWED");
    }

    @Test
    void unassessedPaymentCanBeRejectedButNotApproved() {
        String id = holdUnassessed();
        assertThat(payments.readReview("/{id}", id).<List<String>>get("$.review.allowedActions"))
                .containsExactly("REJECT", "RETRY_ASSESSMENT");

        payments.review(id, "approve").assertProblem(409, "ASSESSMENT_REQUIRED");
        assertThat(payments.status(id)).isEqualTo("FRAUD_REVIEW");

        assertThat(payments.review(id, "reject").<String>get("$.review.status")).isEqualTo("REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"ALLOW, COMPLETED, 1", "REVIEW, FRAUD_REVIEW, 0", "BLOCK, REJECTED, 0"})
    void repeatedAssessmentIsFollowed(FraudDecision decision, String status, int transfers) {
        String id = holdUnassessed();
        fraud.behaveNormally();
        fraud.decide(decision);

        Response response = payments.review(id, "retry-assessment");

        assertThat(response.<String>get("$.review.status")).isEqualTo(status);
        assertThat(response.<String>get("$.review.assessment.decision")).isEqualTo(decision.name());
        assertThat(ledger.transfersFrom(source)).isEqualTo(transfers);
        // The result is final, whatever it is.
        payments.review(id, "retry-assessment").assertProblem(409,
                decision == FraudDecision.REVIEW ? "ASSESSMENT_EXISTS" : "REVIEW_NOT_PENDING");
    }

    @Test
    void repeatedAssessmentSurvivesTheNextOutage() {
        String id = holdUnassessed();

        assertThat(payments.review(id, "retry-assessment").<String>get("$.review.status"))
                .isEqualTo("RETRY_SCHEDULED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();

        fraud.behaveNormally();
        recover(recovery.maxDelay());
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
    }

    @Test
    void repeatedRequestIsCarriedOutOnce() {
        String id = holdForReview();
        UUID actionId = UUID.randomUUID();
        Response first = payments.review(id, "approve", actionId, "Known customer");

        Response second = payments.review(id, "approve", actionId, "Known customer");

        assertThat(first.replayed()).isEqualTo("false");
        assertThat(second.replayed()).isEqualTo("true");
        assertThat(second.body()).isEqualTo(first.body());
        payments.review(id, "approve", actionId, "Another reason").assertProblem(409, "OPERATOR_ACTION_CONFLICT");
        payments.review(id, "reject", actionId, "Known customer").assertProblem(409, "OPERATOR_ACTION_CONFLICT");
        payments.review(holdForReviewWithNewKey(), "approve", actionId, "Known customer")
                .assertProblem(409, "OPERATOR_ACTION_CONFLICT");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(actions(id)).containsExactly("APPROVE ACCEPTED");
    }

    @Test
    void refusedActionIsAlsoRepeatedWithTheSameResult() {
        String id = holdUnassessed();
        UUID actionId = UUID.randomUUID();
        payments.review(id, "approve", actionId, "Known customer").assertProblem(409, "ASSESSMENT_REQUIRED");
        fraud.behaveNormally();
        fraud.decide(FraudDecision.REVIEW);
        payments.review(id, "retry-assessment");

        payments.review(id, "approve", actionId, "Known customer").assertProblem(409, "ASSESSMENT_REQUIRED");

        assertThat(payments.status(id)).isEqualTo("FRAUD_REVIEW");
    }

    @Test
    void simultaneousApprovalsLeadToOneAuthorizationAndOnePosting() throws Exception {
        String id = holdForReview();

        List<Response> responses = Concurrently.run(10, i -> payments.review(id, "approve"));

        assertThat(responses).extracting(Response::status).containsOnlyOnce(200).filteredOn(status -> status == 409)
                .hasSize(9);
        assertThat(actions(id)).hasSize(10).containsOnlyOnce("APPROVE ACCEPTED").contains("APPROVE REFUSED");
        assertThat(payments.readReview("/{id}", id).<List<?>>get("$.approvals")).hasSize(1);
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(database.events(id)).containsOnlyOnce("PAYMENT_REVIEW_APPROVED", "PAYMENT_COMPLETED");
    }

    @Test
    void simultaneousRepetitionsOfOneApprovalAllSucceed() throws Exception {
        String id = holdForReview();
        UUID actionId = UUID.randomUUID();

        List<Response> responses = Concurrently.run(10, i -> payments.review(id, "approve", actionId, "Known"));

        assertThat(responses).extracting(Response::status).containsOnly(200);
        assertThat(responses).extracting(Response::replayed).containsOnlyOnce("false");
        assertThat(actions(id)).containsExactly("APPROVE ACCEPTED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }

    @Test
    void approvalAndRejectionExcludeEachOther() throws Exception {
        for (int round = 0; round < 5; round++) {
            String id = holdForReviewWithNewKey();
            long before = ledger.transfersFrom(source);

            List<Response> responses = Concurrently.run(2,
                    i -> payments.review(id, i == 0 ? "approve" : "reject"));

            assertThat(responses).extracting(Response::status).containsExactlyInAnyOrder(200, 409);
            boolean approved = responses.getFirst().status() == 200;
            assertThat(payments.status(id)).isEqualTo(approved ? "COMPLETED" : "REJECTED");
            assertThat(ledger.transfersFrom(source) - before).isEqualTo(approved ? 1 : 0);
        }
    }

    @Test
    void accountThatWasFrozenMeanwhileStopsAnApprovedPayment() {
        String id = holdForReview();
        accounts.hasAccount(source, "FROZEN", "USD");

        Response response = payments.review(id, "approve");

        assertThat(response.<String>get("$.action.outcome")).isEqualTo("ACCEPTED");
        assertThat(response.<String>get("$.review.status")).isEqualTo("REJECTED");
        assertThat(response.<String>get("$.review.reasonCode")).isEqualTo("ACCOUNT_FROZEN");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @Test
    void balanceThatIsNoLongerSufficientStopsAnApprovedPayment() {
        String id = holdForReview();
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));

        Response response = payments.review(id, "approve");

        assertThat(response.<String>get("$.review.status")).isEqualTo("REJECTED");
        assertThat(response.<String>get("$.review.reasonCode")).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(ledger.transfersFrom(source)).isZero();
        assertThat(database.events(id)).endsWith("PAYMENT_REVIEW_APPROVED", "PAYMENT_REJECTED");
    }

    @Test
    void expiredApprovalNeedsAnotherOne() {
        String id = holdForReview();
        ledger.failAlways(new Fault.Problem(503, "LEDGER_BUSY"));
        assertThat(payments.review(id, "approve").<String>get("$.review.status")).isEqualTo("RETRY_SCHEDULED");
        ledger.behaveNormally();

        recover(review.approvalValidity());

        Response held = payments.readReview("/{id}", id);
        assertThat(held.<String>get("$.review.status")).isEqualTo("FRAUD_REVIEW");
        assertThat(held.<String>get("$.review.reasonCode")).isEqualTo("REVIEW_APPROVAL_EXPIRED");
        assertThat(held.<String>get("$.review.category")).isEqualTo("FRAUD_DECISION");
        assertThat(ledger.transfersFrom(source)).isZero();

        assertThat(payments.review(id, "approve").<String>get("$.review.status")).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(payments.readReview("/{id}", id).<List<?>>get("$.approvals")).hasSize(2);
        assertThat(ledger.postingRequestsFor(source)).extracting(LedgerStub.Request::referenceId)
                .hasSize(2).containsOnly(ledger.postingRequestsFor(source).getFirst().referenceId());
    }

    @Test
    void approvalStaysValidDuringAShortOutage() {
        String id = holdForReview();
        ledger.failNext(new Fault.Problem(503, "LEDGER_BUSY"));
        payments.review(id, "approve");

        recover(recovery.maxDelay());

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    /** Expiry proves nothing about a request that was already sent. */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    void lostResponseAfterApprovalIsRecoveredEvenOnceTheApprovalExpired(boolean committed) {
        String id = holdForReview();
        ledger.failNext(committed ? new Fault.LostResponse() : new Fault.LostRequest());
        assertThat(payments.review(id, "approve").<String>get("$.review.status")).isEqualTo("PENDING_CONFIRMATION");
        payments.review(id, "reject").assertProblem(409, "REVIEW_NOT_PENDING");

        recover(review.approvalValidity().multipliedBy(2));

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(ledger.postingRequestsFor(source)).extracting(LedgerStub.Request::referenceId)
                .containsOnly(ledger.postingRequestsFor(source).getFirst().referenceId());
    }

    @Test
    void crashDirectlyAfterTheApprovalIsRecovered() {
        String id = holdForReview();
        database.failOnInsert("payment_attempts", "TRUE");
        assertThat(payments.review(id, "approve").<String>get("$.review.status")).isEqualTo("VALIDATING");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        database.stopFailing();

        recover(recovery.leaseDuration().plusSeconds(1));

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void decisionIsNotStoredWithoutItsEvent() {
        String id = holdForReview();
        database.failOnInsert("outbox_events", "NEW.event_type = 'PAYMENT_REVIEW_APPROVED'");

        payments.review(id, "approve").assertProblem(500, "INTERNAL_ERROR");

        assertThat(payments.status(id)).isEqualTo("FRAUD_REVIEW");
        assertThat(actions(id)).isEmpty();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @Test
    void waitingPaymentsCanBeFound() {
        String assessed = holdForReview();
        String reference = payments.read("/api/v1/payments/{id}", assessed).get("$.paymentReference");
        String unassessed = holdUnassessed();

        assertThat(payments.readReview("?category=FRAUD_DECISION&size=100&sort=updatedAt,desc")
                .<List<String>>get("$.content[*].paymentId")).contains(assessed).doesNotContain(unassessed);
        assertThat(payments.readReview("?category=FRAUD_SCREENING_UNAVAILABLE&size=100&sort=updatedAt,desc")
                .<List<String>>get("$.content[*].paymentId")).contains(unassessed).doesNotContain(assessed);
        assertThat(payments.readReview("?reference={reference}", reference)
                .<List<String>>get("$.content[*].paymentId")).containsExactly(assessed);
        payments.readReview("?category=NONE").assertProblem(400, "INVALID_PAYMENT_REQUEST");
        payments.readReview("?sort=reason").assertProblem(400, "INVALID_PAYMENT_REQUEST");
        payments.readReview("/{id}", UUID.randomUUID()).assertProblem(404, "PAYMENT_NOT_FOUND");
    }

    private String holdForReview() {
        fraud.decide(FraudDecision.REVIEW);
        return payments.pay(key, request).assertStatus(202, "FRAUD_REVIEW").id();
    }

    private String holdForReviewWithNewKey() {
        fraud.decide(FraudDecision.REVIEW);
        return payments.pay(newKey(), request).assertStatus(202, "FRAUD_REVIEW").id();
    }

    private String holdUnassessed() {
        fraud.failAlways(FRAUD_SERVICE_DOWN);
        String id = payments.pay(newKey(), request).id();
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            recover(recovery.maxDelay());
        }
        assertThat(payments.status(id)).isEqualTo("FRAUD_REVIEW");
        return id;
    }

    private List<String> actions(String id) {
        return database.asOwner().queryForList("SELECT action_type || ' ' || outcome FROM operator_actions "
                + "WHERE payment_id = ? ORDER BY recorded_order", String.class, UUID.fromString(id));
    }

    private void recover(Duration later) {
        clock.advance(later);
        worker.recoverDueWork();
    }
}
