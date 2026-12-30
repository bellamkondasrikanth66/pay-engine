package com.payengine.payment.review;

import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database refuses even if the application asked for it. */
@IntegrationTest
class ApprovalConstraintsIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private FraudServiceStub fraud;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private MutableClock clock;

    private JdbcTemplate service;

    private UUID held;

    @BeforeEach
    void holdPayment() {
        payments.reset();
        service = database.asService();
        fraud.decide(FraudDecision.REVIEW);
        held = UUID.fromString(payments.pay("6000").id());
    }

    @AfterEach
    void reset() {
        payments.reset();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "status = 'VALIDATING', next_retry_at = now(), failure_code = NULL           | ck_payments_fraud_outcome",
            "status = 'PROCESSING', next_retry_at = now(), failure_code = NULL           | ck_payments_fraud_outcome",
            "fraud_approval_id = gen_random_uuid(), fraud_approval_expires_at = now()    | tr_payments",
            "fraud_decision = 'ALLOW'                                                    | already has a fraud assessment"
    })
    void heldPaymentCannotContinueWithoutAnApproval(String change, String problem) {
        assertThatThrownBy(() -> update(held, change)).satisfies(ex -> assertThat(ex.getMessage())
                .containsAnyOf(problem, "cannot change now"));
    }

    @ParameterizedTest
    @CsvSource({"REJECTED, REVIEW_REJECTED"})
    void heldPaymentCannotBeRejectedWithoutAnOperator(String status, String code) {
        assertThatThrownBy(() -> PaymentDatabase.transactionOn(service).executeWithoutResult(transaction -> {
            update(held, "status = '" + status + "', failure_code = '" + code + "'");
            service.update("INSERT INTO payment_status_history (payment_id, previous_status, new_status, "
                    + "description, correlation_id, occurred_at) VALUES (?, 'FRAUD_REVIEW', ?, 'Test', 'test', now())",
                    held, status);
        })).hasStackTraceContaining("without an operator");
    }

    @Test
    void approvalFitsOnlyItsOwnPayment() {
        ledger.failNext(new LedgerStub.Fault.Problem(503, "LEDGER_BUSY"));
        payments.review(held.toString(), "approve");
        UUID other = UUID.fromString(payments.pay("6000").id());

        assertThatThrownBy(() -> service.update("""
                UPDATE payments SET status = 'VALIDATING', failure_code = NULL, next_retry_at = now(),
                    (fraud_approval_id, fraud_approval_expires_at) = (
                        SELECT fraud_approval_id, fraud_approval_expires_at FROM payments WHERE id = ?)
                WHERE id = ?
                """, held, other)).hasMessageContaining("fk_payments_fraud_approval");
    }

    /** Whatever differs from the held payment, the approval cannot be used for it. */
    @ParameterizedTest
    @CsvSource({"amount, 5999.99", "source_account_id, 11111111-1111-4111-8111-111111111111",
            "destination_account_id, 11111111-1111-4111-8111-111111111111",
            "ledger_reference_id, 11111111-1111-4111-8111-111111111111",
            "fraud_assessment_id, 11111111-1111-4111-8111-111111111111"})
    void approvalFitsOnlyTheExactDetails(String column, String value) {
        UUID approval = insertApproval("{\"" + column + "\": \"" + value + "\"}");

        assertThatThrownBy(() -> service.update("""
                UPDATE payments SET status = 'VALIDATING', failure_code = NULL, next_retry_at = now(),
                    fraud_approval_id = ?, fraud_approval_expires_at = '2100-01-01' WHERE id = ?
                """, approval, held)).hasMessageContaining("fk_payments_fraud_approval");
    }

    @ParameterizedTest
    @CsvSource({"BLOCK", "ALLOW"})
    void onlyAReviewCanBeApproved(String decision) {
        assertThatThrownBy(() -> insertApproval("{\"fraud_decision\": \"" + decision + "\"}"))
                .hasMessageContaining("ck_payment_approvals_decision");
    }

    @Test
    void approvalNeedsTheOperatorsAction() {
        assertThatThrownBy(() -> service.update("""
                INSERT INTO payment_approvals SELECT (jsonb_populate_record(NULL::payment_approvals,
                    to_jsonb(payment) || jsonb_build_object('id', gen_random_uuid(), 'payment_id', payment.id,
                    'operator', 'nobody', 'approved_at', '2026-01-01T00:00:00Z', 'expires_at',
                    '2100-01-01T00:00:00Z'))).* FROM payments payment WHERE id = ?
                """, held)).hasMessageContaining("fk_payment_approvals_action");
    }

    @Test
    void expiredApprovalCannotBeUsed() {
        ledger.failNext(new LedgerStub.Fault.Problem(503, "LEDGER_BUSY"));
        payments.review(held.toString(), "approve");
        assertThat(payments.status(held.toString())).isEqualTo("RETRY_SCHEDULED");

        assertThatThrownBy(() -> service.update("UPDATE payments SET status = 'PROCESSING', "
                + "updated_at = fraud_approval_expires_at WHERE id = ?", held)).hasMessageContaining("has expired");
        assertThatThrownBy(() -> update(held, "fraud_approval_expires_at = '2100-01-01'"))
                .hasMessageContaining("fk_payments_fraud_approval");
    }

    @Test
    void openOutcomeCannotBeCompletedWithoutEvidence() {
        fraud.decide(FraudDecision.ALLOW);
        ledger.failNext(new LedgerStub.Fault.WrongAmount("1.00"));
        UUID id = UUID.fromString(payments.pay("10").assertStatus(202, "MANUAL_REVIEW").id());

        assertThatThrownBy(() -> PaymentDatabase.transactionOn(service).executeWithoutResult(transaction -> {
            update(id, "status = 'COMPLETED', failure_code = NULL, completed_at = now(), "
                    + "ledger_transaction_id = gen_random_uuid()");
            service.update("INSERT INTO payment_status_history (payment_id, previous_status, new_status, "
                    + "description, correlation_id, occurred_at) VALUES (?, 'MANUAL_REVIEW', 'COMPLETED', 'Test', "
                    + "'test', now())", id);
        })).hasStackTraceContaining("without an operator");
    }

    /** Stores an approval of the held payment, with some details changed. */
    private UUID insertApproval(String changes) {
        UUID id = UUID.randomUUID();
        PaymentDatabase.transactionOn(service).executeWithoutResult(status -> {
            service.update("""
                    INSERT INTO operator_actions (action_id, action_type, payment_id, operator, reason, outcome,
                        previous_status, new_status, correlation_id, occurred_at)
                    VALUES (?, 'APPROVE', ?, 'test', 'Test', 'ACCEPTED', 'FRAUD_REVIEW', 'VALIDATING', 'test', now())
                    """, id, held);
            service.update("""
                    INSERT INTO payment_approvals SELECT (jsonb_populate_record(NULL::payment_approvals,
                        to_jsonb(payment) || jsonb_build_object('id', ?::text, 'payment_id', payment.id,
                        'operator', 'test', 'approved_at', '2026-01-01T00:00:00Z', 'expires_at',
                        '2100-01-01T00:00:00Z') || ?::jsonb)).* FROM payments payment WHERE id = ?
                    """, id.toString(), changes, held);
        });
        return id;
    }

    private void update(UUID id, String change) {
        service.update("UPDATE payments SET " + change + " WHERE id = ?", id);
    }
}
