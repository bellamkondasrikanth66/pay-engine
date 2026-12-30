package com.payengine.payment.payment;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.FraudServiceStub.Fault;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

/** No payment reaches the ledger without an approval, whatever happens to the fraud service. */
@IntegrationTest
class FraudScreeningIT {

    private static final Fault DOWN = new Fault.Problem(503, "SERVICE_DOWN");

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
    private MutableClock clock;

    private final String key = newKey();

    private UUID source;

    private UUID destination;

    static Stream<Fault> outages() {
        return Stream.of(new Fault.LostRequest(), new Fault.LostResponse(), DOWN,
                new Fault.Problem(503, "FRAUD_SERVICE_BUSY"), new Fault.Problem(500, "INTERNAL_ERROR"),
                new Fault.Unusable("{}"));
    }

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
    void allowedPaymentIsSentAndKeepsItsAssessment() {
        String id = pay().assertStatus(201, "COMPLETED").id();

        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(fraud.requestsFor(source)).hasSize(1);
        assertThat(assessmentOf(id)).isEqualTo("ALLOW 0 LOW {}");
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_COMPLETED");
    }

    @Test
    void blockedPaymentIsRejectedBeforeTheLedger() {
        fraud.decide(FraudDecision.BLOCK);

        Response response = pay().assertProblem(422, "PAYMENT_DECLINED");

        String id = response.get("$.payment.id");
        assertThat(response.<String>get("$.payment.status")).isEqualTo("REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(payments.history(id)).containsExactly("INITIATED", "VALIDATING", "REJECTED");
        assertThat(database.attempts(id)).containsExactly("ACCOUNT_VALIDATION SUCCEEDED",
                "FRAUD_ASSESSMENT SUCCEEDED");
        assertThat(assessmentOf(id)).isEqualTo("BLOCK 100 HIGH {HIGH_TRANSACTION_AMOUNT,TRANSACTION_AMOUNT_LIMIT}");
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_REJECTED");
        payments.refund(id).assertProblem(422, "REFUND_NOT_ALLOWED");
    }

    @Test
    void suspiciousPaymentIsHeldBeforeTheLedger() {
        fraud.decide(FraudDecision.REVIEW);

        Response response = pay().assertStatus(202, "FRAUD_REVIEW");

        String id = response.id();
        assertThat(response.<String>get("$.failureCode")).isEqualTo("FRAUD_REVIEW_REQUIRED");
        assertThat(payments.history(id)).containsExactly("INITIATED", "VALIDATING", "FRAUD_REVIEW");
        assertThat(assessmentOf(id)).isEqualTo("REVIEW 50 MEDIUM {HIGH_TRANSACTION_AMOUNT}");
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_FRAUD_REVIEW");
        assertThat(payments.read("/api/v1/payments?status=FRAUD_REVIEW&accountId={id}", source)
                .<List<String>>get("$.content[*].id")).containsExactly(id);
        payments.refund(id).assertProblem(409, "INVALID_PAYMENT_STATE");

        // Nothing releases it: not recovery, not a repeated request, not a change of the rules.
        fraud.decide(FraudDecision.ALLOW);
        recoverAfterRetryDelay();
        assertThat(pay().assertStatus(202, "FRAUD_REVIEW").id()).isEqualTo(id);
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(fraud.requestsFor(source)).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(value = FraudDecision.class, names = {"REVIEW", "BLOCK"})
    void customersDoNotLearnWhatTriggeredTheScreening(FraudDecision decision) {
        fraud.decide(decision);
        String body = pay().body();
        String id = payments.read("/api/v1/payments?accountId={id}", source).get("$.content[0].id");

        assertThat(body + payments.read("/api/v1/payments/{id}/history", id).body())
                .doesNotContainIgnoringCase("risk").doesNotContainIgnoringCase("rule")
                .doesNotContainIgnoringCase("score").doesNotContainIgnoringCase("assessment")
                .doesNotContain("HIGH_TRANSACTION_AMOUNT", "TRANSACTION_AMOUNT_LIMIT");
    }

    @ParameterizedTest
    @MethodSource("outages")
    void paymentWaitsForTheFraudServiceAndIsPostedOnce(Fault outage) {
        fraud.failNext(outage);
        String id = pay().assertStatus(202, "RETRY_SCHEDULED").id();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED");
        assertThat(assessmentOf(id)).isNull();
        assertThat(payments.read("/api/v1/payments/{id}/history", id).<String>get("$[2].reasonCode"))
                .isEqualTo("FRAUD_SCREENING_UNAVAILABLE");

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(fraud.requestsFor(source)).hasSize(2).containsOnly(fraud.requestsFor(source).getFirst());
        assertThat(payments.history(id)).containsExactly("INITIATED", "VALIDATING", "RETRY_SCHEDULED",
                "VALIDATING", "PROCESSING", "COMPLETED");
    }

    /** The first decision stands, even if the payment service learns about it late. */
    @Test
    void lostAnswerDoesNotLeadToAnotherDecision() {
        fraud.decide(FraudDecision.BLOCK);
        fraud.failNext(new Fault.LostResponse());
        String id = pay().assertStatus(202, "RETRY_SCHEDULED").id();
        assertThat(fraud.hasAssessed(id)).isTrue();
        fraud.decide(FraudDecision.ALLOW);

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("REJECTED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @Test
    void longOutageEndsInReviewAndNeverInATransferOrARejection() {
        fraud.failAlways(DOWN);
        String id = pay().id();

        for (int i = 0; i < recovery.maxAttempts(); i++) {
            assertThat(payments.status(id)).isEqualTo("RETRY_SCHEDULED");
            recoverAfterRetryDelay();
        }

        Response payment = payments.read("/api/v1/payments/{id}", id).assertStatus(200, "FRAUD_REVIEW");
        assertThat(payment.<String>get("$.failureCode")).isEqualTo("FRAUD_SCREENING_UNAVAILABLE");
        assertThat(payment.<String>get("$.failureReason")).contains("No money was moved");
        assertThat(assessmentOf(id)).isNull();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(fraud.requestsFor(source)).hasSize(1 + recovery.maxAttempts());
        assertThat(database.events(id)).containsExactly("PAYMENT_INITIATED", "PAYMENT_FRAUD_REVIEW");
    }

    @ParameterizedTest
    @ValueSource(strings = {"409 ASSESSMENT_CONFLICT", "400 INVALID_FRAUD_REQUEST"})
    void refusedScreeningIsHeldWithoutRepeatingIt(String refusal) {
        fraud.failNext(new Fault.Problem(Integer.parseInt(refusal.split(" ")[0]), refusal.split(" ")[1]));

        Response response = pay().assertStatus(202, "FRAUD_REVIEW");

        assertThat(response.<String>get("$.failureCode")).isEqualTo("FRAUD_SCREENING_FAILED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(fraud.requestsFor(source)).hasSize(1);
    }

    @Test
    void approvedPaymentThatWaitsForTheLedgerIsNotScreenedAgain() {
        ledger.failNext(new LedgerStub.Fault.Problem(503, "LEDGER_BUSY"));
        String id = pay().assertStatus(202, "RETRY_SCHEDULED").id();
        fraud.failAlways(DOWN);

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(fraud.requestsFor(source)).hasSize(1);
        assertThat(database.attempts(id)).containsExactly("ACCOUNT_VALIDATION SUCCEEDED",
                "FRAUD_ASSESSMENT SUCCEEDED", "LEDGER_TRANSFER UNAVAILABLE", "ACCOUNT_VALIDATION SUCCEEDED",
                "LEDGER_TRANSFER SUCCEEDED");
    }

    static Stream<LedgerStub.Fault> unansweredLedgerRequests() {
        return Stream.of(new LedgerStub.Fault.LostResponse(), new LedgerStub.Fault.LostRequest());
    }

    @ParameterizedTest
    @MethodSource("unansweredLedgerRequests")
    void unansweredLedgerRequestIsResolvedWhileTheFraudServiceIsDown(LedgerStub.Fault fault) {
        ledger.failNext(fault);
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        fraud.failAlways(DOWN);

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(fraud.requestsFor(source)).hasSize(1);
    }

    /** Recreates what migration V5 leaves behind for a payment that was already on its way. */
    @Test
    void paymentSentBeforeScreeningExistedIsConfirmedWithoutIt() {
        ledger.failNext(new LedgerStub.Fault.LostResponse());
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        database.asOwner().execute("""
                ALTER TABLE payments DISABLE TRIGGER tr_payments_fraud_assessment_immutable;
                UPDATE payments SET fraud_screening_required = FALSE, fraud_assessment_id = NULL,
                    fraud_decision = NULL, fraud_risk_score = NULL, fraud_risk_level = NULL,
                    fraud_triggered_rules = NULL, fraud_assessed_at = NULL WHERE id = '%s';
                ALTER TABLE payments ENABLE TRIGGER tr_payments_fraud_assessment_immutable;
                """.formatted(id));
        fraud.failAlways(DOWN);

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(fraud.requestsFor(source)).hasSize(1);
        payments.refund(id).assertStatus(201, "COMPLETED");
    }

    @Test
    void crashBeforeTheDecisionWasStoredLeadsToTheSameDecision() {
        database.failWhen("payments", "NEW.fraud_decision IS NOT NULL");
        String id = pay().assertStatus(202, "VALIDATING").id();
        assertThat(fraud.hasAssessed(id)).isTrue();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void crashAfterTheApprovalContinuesWithTheStoredDecision() {
        database.failWhen("payments", "NEW.status = 'PROCESSING'");
        String id = pay().assertStatus(202, "VALIDATING").id();
        assertThat(assessmentOf(id)).startsWith("ALLOW");
        fraud.failAlways(DOWN);

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(fraud.requestsFor(source)).hasSize(1);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void simultaneousIdenticalRequestsAreAssessedAndPostedOnce() throws Exception {
        List<Response> responses = Concurrently.run(20, i -> pay());

        assertThat(responses).extracting(Response::id).containsOnly(responses.getFirst().id());
        assertThat(fraud.requestsFor(source)).hasSize(1);
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }

    @Test
    void paymentWithUnusableAccountIsNotAssessed() {
        accounts.hasAccount(source, "FROZEN", "USD");

        pay().assertProblem(422, "ACCOUNT_FROZEN");

        assertThat(fraud.requestsFor(source)).isEmpty();
    }

    @Test
    void refundsDoNotNeedTheFraudService() {
        String id = pay().id();
        fraud.failAlways(DOWN);

        payments.refund(id).assertStatus(201, "COMPLETED");

        assertThat(fraud.requestsFor(source)).hasSize(1);
    }

    private Response pay() {
        return payments.pay(key, body(source, destination, "200"));
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }

    private void recoverAfterLeaseExpiry() {
        database.stopFailing();
        clock.advance(recovery.leaseDuration().plusSeconds(1));
        assertThat(worker.recoverDueWork()).isEqualTo(1);
    }

    /** Null if the payment has no assessment. */
    private String assessmentOf(String id) {
        Map<String, Object> row = database.asOwner().queryForMap("SELECT fraud_assessment_id, fraud_decision || ' ' "
                + "|| fraud_risk_score || ' ' || fraud_risk_level || ' ' || fraud_triggered_rules::text AS summary "
                + "FROM payments WHERE id = ?", UUID.fromString(id));
        assertThat(row.get("fraud_assessment_id") == null).isEqualTo(row.get("summary") == null);
        return (String) row.get("summary");
    }
}
