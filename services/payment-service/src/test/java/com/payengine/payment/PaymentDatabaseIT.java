package com.payengine.payment;

import java.util.UUID;

import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rules that must hold even if the application has a bug. */
@IntegrationTest
class PaymentDatabaseIT {

    @Autowired
    private Flyway flyway;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private PaymentTestClient payments;

    private JdbcTemplate service;

    private UUID payment;

    @BeforeEach
    void completeAndRefundPayment() {
        payments.reset();
        service = database.asService();
        payment = UUID.fromString(payments.pay("10").id());
        payments.refund(payment.toString());
    }

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE payment_status_history SET new_status = 'FAILED'",
            "DELETE FROM payment_status_history",
            "TRUNCATE payment_status_history",
            "UPDATE payment_attempts SET outcome = 'SUCCEEDED'",
            "DELETE FROM payment_attempts",
            "UPDATE payment_idempotency SET request_fingerprint = ''",
            "DELETE FROM payment_idempotency",
            "UPDATE operator_actions SET operator = 'someone else'",
            "DELETE FROM operator_actions",
            "UPDATE payment_approvals SET expires_at = '9999-01-01'",
            "DELETE FROM payment_approvals"
    })
    void recordsOfThePastCannotBeChanged(String statement) {
        assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwner().execute(statement)).hasMessageContaining("immutable");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE payments SET amount = 1",
            "UPDATE payments SET ledger_reference_id = gen_random_uuid()",
            "UPDATE payments SET ledger_idempotency_key = 'new'",
            "UPDATE payments SET fraud_screening_required = FALSE",
            "UPDATE payments SET trace_parent = NULL",
            "UPDATE refunds SET ledger_reference_id = gen_random_uuid()",
            "UPDATE refunds SET original_ledger_transaction_id = gen_random_uuid()",
            "DELETE FROM payments",
            "DELETE FROM refunds",
            "CREATE TABLE notes (id INTEGER)"
    })
    void serviceCannotChangeWhatAPaymentIsFor(String statement) {
        assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
    }

    @Test
    void statusCannotChangeWithoutHistory() {
        assertViolates("tr_payments_status_has_history", "UPDATE payments SET status = 'COMPLETED' WHERE id = ?");
    }

    @Test
    void paymentsAndRefundsNeedAnIdempotencyRecord() {
        assertThatThrownBy(() -> PaymentDatabase.transactionOn(service).executeWithoutResult(status -> {
            UUID copy = UUID.randomUUID();
            service.update("""
                    INSERT INTO payments SELECT (jsonb_populate_record(payment, jsonb_build_object(
                        'id', ?::text, 'payment_reference', 'PAY-COPY', 'ledger_reference_id', gen_random_uuid(),
                        'ledger_idempotency_key', gen_random_uuid(), 'ledger_transaction_id', gen_random_uuid(),
                        'fraud_assessment_id', gen_random_uuid()))).*
                    FROM payments payment WHERE id = ?
                    """, copy.toString(), payment);
            service.update("INSERT INTO payment_status_history (payment_id, new_status, description, "
                    + "correlation_id, occurred_at) VALUES (?, 'REFUNDED', 'Copy', 'copy', now())", copy);
        })).hasStackTraceContaining("has no idempotency record");
    }

    @Test
    void completedPaymentNeedsItsLedgerTransaction() {
        assertViolates("ck_payments_completion", "UPDATE payments SET ledger_transaction_id = NULL WHERE id = ?");
    }

    @ParameterizedTest
    @CsvSource({"payments, REJECTED", "payments, FAILED", "refunds, REJECTED", "refunds, FAILED"})
    void unansweredLedgerRequestCannotBeCalledUnsuccessful(String table, String status) {
        String update = table.equals("payments")
                ? "UPDATE payments SET status = ?, failure_code = 'TEST', completed_at = NULL, "
                        + "unconfirmed_submission_at = now(), ledger_transaction_id = NULL WHERE id = ?"
                : "UPDATE refunds SET status = ?, failure_code = 'TEST', completed_at = NULL, "
                        + "unconfirmed_submission_at = now(), ledger_reversal_id = NULL WHERE payment_id = ?";
        assertThatThrownBy(() -> database.asOwner().update(update, status, payment))
                .hasMessageContaining("ck_" + table + "_no_contradiction");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "fraud_decision = 'BLOCK'",
            "fraud_risk_score = 99",
            "fraud_assessment_id = gen_random_uuid()",
            "fraud_assessment_id = NULL, fraud_decision = NULL, fraud_risk_score = NULL, fraud_risk_level = NULL, "
                    + "fraud_triggered_rules = NULL, fraud_assessed_at = NULL"
    })
    void storedFraudAssessmentCannotChange(String change) {
        assertThatThrownBy(() -> service.update("UPDATE payments SET " + change + " WHERE id = ?", payment))
                .hasMessageContaining("already has a fraud assessment");
    }

    /** The copy is changed on insertion, because a stored assessment cannot be. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"fraud_decision\": null}      | ck_payments_fraud_assessment",
            "{\"fraud_decision\": \"BLOCK\"}   | ck_payments_fraud_outcome",
            "{\"fraud_decision\": \"REVIEW\"}  | ck_payments_fraud_outcome",
            "{\"fraud_decision\": \"MAYBE\"}   | ck_payments_fraud_values",
            "{\"fraud_risk_score\": 101}     | ck_payments_fraud_values"
    })
    void noPaymentReachesTheLedgerWithoutAnApproval(String changes, String constraint) {
        assertThatThrownBy(() -> service.update("""
                INSERT INTO payments SELECT (jsonb_populate_record(payment, jsonb_build_object(
                    'id', gen_random_uuid(), 'payment_reference', 'PAY-COPY', 'ledger_reference_id',
                    gen_random_uuid(), 'ledger_idempotency_key', gen_random_uuid(), 'ledger_transaction_id',
                    gen_random_uuid(), 'fraud_assessment_id', gen_random_uuid()) || ?::jsonb)).*
                FROM payments payment WHERE id = ?
                """, changes, payment)).hasMessageContaining(constraint);
    }

    @Test
    void unscreenedPaymentCannotBeSent() {
        assertThatThrownBy(() -> service.update("""
                INSERT INTO payments SELECT (jsonb_populate_record(payment, jsonb_build_object(
                    'id', gen_random_uuid(), 'payment_reference', 'PAY-COPY', 'ledger_reference_id',
                    gen_random_uuid(), 'ledger_idempotency_key', gen_random_uuid(), 'ledger_transaction_id', NULL,
                    'completed_at', NULL, 'status', 'PROCESSING', 'next_retry_at', now(),
                    'fraud_assessment_id', NULL, 'fraud_decision', NULL, 'fraud_risk_score', NULL,
                    'fraud_risk_level', NULL, 'fraud_triggered_rules', NULL, 'fraud_assessed_at', NULL))).*
                FROM payments payment WHERE id = ?
                """, payment)).hasMessageContaining("ck_payments_screened");
    }

    @Test
    void unfinishedPaymentMustRemainRecoverable() {
        assertViolates("ck_payments_recoverable", "UPDATE payments SET status = 'PROCESSING', completed_at = NULL, "
                + "ledger_transaction_id = NULL WHERE id = ?");
        assertViolates("ck_payments_recoverable", "UPDATE payments SET next_retry_at = now() WHERE id = ?");
    }

    @Test
    void paymentCannotHaveTwoSuccessfulRefunds() {
        assertThatThrownBy(() -> database.asOwner().update("""
                INSERT INTO refunds SELECT (jsonb_populate_record(refund, jsonb_build_object(
                    'id', gen_random_uuid(), 'refund_reference', 'REF-SECOND', 'ledger_reference_id',
                    gen_random_uuid(), 'ledger_idempotency_key', gen_random_uuid(), 'ledger_reversal_id',
                    gen_random_uuid()))).* FROM refunds refund WHERE payment_id = ?
                """, payment)).hasMessageContaining("ux_refunds_one_per_payment");
    }

    @ParameterizedTest
    @CsvSource({
            "payment_service, account_db",
            "payment_service, ledger_db",
            "payment_service, fraud_db",
            "payment_owner, account_db",
            "payment_owner, ledger_db",
            "account_service, payment_db",
            "ledger_service, payment_db",
            "fraud_service, payment_db",
            "fraud_owner, payment_db",
            "ledger_owner, payment_db"
    })
    void servicesCannotReachEachOthersDatabases(String user, String databaseName) {
        assertThatThrownBy(() -> database.connect(user, databaseName).execute("SELECT 1"))
                .hasRootCauseMessage("FATAL: permission denied for database \"" + databaseName + "\"\n"
                        + "  Detail: User does not have CONNECT privilege.");
    }

    private void assertViolates(String constraint, String statement) {
        assertThatThrownBy(() -> database.asOwner().update(statement, payment)).satisfies(ex ->
                assertThat(ex.getMessage() + ex.getCause().getMessage()).containsAnyOf(constraint,
                        "has a status without history"));
    }
}
