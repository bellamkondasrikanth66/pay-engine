package com.payengine.fraud;

import java.util.UUID;

import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.IntegrationTest;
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
class FraudDatabaseIT {

    @Autowired
    private Flyway flyway;

    @Autowired
    private FraudDatabase database;

    private JdbcTemplate service;

    private final UUID payment = UUID.randomUUID();

    @BeforeEach
    void connect() {
        service = database.asService();
    }

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4");
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void allowsOneAssessmentPerPayment() {
        assess(payment, 0, "LOW", "ALLOW", false);

        assertThatThrownBy(() -> assess(payment, 0, "LOW", "ALLOW", false))
                .hasMessageContaining("uq_risk_assessments_payment_id");
    }

    @ParameterizedTest
    @CsvSource({
            "39,MEDIUM,REVIEW,false,ck_risk_assessments_decision",
            "40,LOW,ALLOW,false,ck_risk_assessments_decision",
            "80,MEDIUM,REVIEW,false,ck_risk_assessments_decision",
            "80,HIGH,ALLOW,false,ck_risk_assessments_decision",
            "101,HIGH,BLOCK,false,ck_risk_assessments_decision",
            "-1,LOW,ALLOW,false,ck_risk_assessments_decision",
            "90,HIGH,BLOCK,true,ck_risk_assessments_hard_block"
    })
    void refusesContradictoryDecisions(int score, String level, String decision, boolean hard, String constraint) {
        assertThatThrownBy(() -> assess(payment, score, level, decision, hard)).hasMessageContaining(constraint);
    }

    @Test
    void refusesResultsWithoutAssessmentUnknownRulesAndPointsWithoutReason() {
        UUID assessment = assess(payment, 0, "LOW", "ALLOW", false);

        assertThatThrownBy(() -> result(UUID.randomUUID(), "HIGH_ROLLING_VOLUME", false, 0))
                .hasMessageContaining("fk_risk_assessment_results_assessment");
        assertThatThrownBy(() -> result(assessment, "UNKNOWN", false, 0))
                .hasMessageContaining("fk_risk_assessment_results_rule");
        assertThatThrownBy(() -> result(assessment, "HIGH_ROLLING_VOLUME", false, 10))
                .hasMessageContaining("ck_risk_assessment_results_points");
        result(assessment, "HIGH_ROLLING_VOLUME", true, 10);
        assertThatThrownBy(() -> result(assessment, "HIGH_ROLLING_VOLUME", true, 10))
                .hasMessageContaining("uq_risk_assessment_results_rule");
    }

    @Test
    void refusesActivityThatIsNeitherAttemptNorOutcome() {
        assertThatThrownBy(() -> activity(null, null, false)).hasMessageContaining("ck_payment_activity_known");
        assertThatThrownBy(() -> activity("COMPLETED", "now()", true))
                .hasMessageContaining("ck_payment_activity_failure");
        assertThatThrownBy(() -> activity("COMPLETED", null, false)).hasMessageContaining("ck_payment_activity");
        activity("REJECTED", "now()", true);
        assertThatThrownBy(() -> activity("REJECTED", "now()", true)).hasMessageContaining("pk_payment_activity");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE risk_assessments SET decision = 'ALLOW'",
            "DELETE FROM risk_assessments",
            "UPDATE risk_assessment_results SET triggered = FALSE",
            "DELETE FROM risk_assessment_results",
            "UPDATE fraud_alerts SET status = 'OPEN'",
            "DELETE FROM fraud_alerts",
            "UPDATE fraud_rule_versions SET risk_points = 0",
            "DELETE FROM fraud_rule_versions",
            "INSERT INTO fraud_rules SELECT * FROM fraud_rules",
            "UPDATE fraud_rules SET rule_code = 'X'",
            "DELETE FROM fraud_rules",
            "UPDATE payment_activity SET amount = 1",
            "DELETE FROM payment_activity",
            "UPDATE processed_events SET event_id = gen_random_uuid()",
            "DELETE FROM processed_events",
            "TRUNCATE account_locks",
            "CREATE TABLE notes (id INTEGER)"
    })
    void serviceCannotRewriteHistory(String statement) {
        assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
    }

    @ParameterizedTest
    @ValueSource(strings = {"risk_assessments", "risk_assessment_results", "fraud_rule_versions"})
    void notEvenTheOwnerCanRewriteHistory(String table) {
        assertThatThrownBy(() -> database.asOwner().execute("DELETE FROM " + table))
                .hasMessageContaining("records are immutable");
        assertThatThrownBy(() -> database.asOwner().execute("TRUNCATE " + table + " CASCADE"))
                .hasMessageContaining("records are immutable");
    }

    @Test
    void aRuleCannotDisagreeWithItsCurrentVersion() {
        assertThatThrownBy(() -> service.update("UPDATE fraud_rules SET current_version = 100000"))
                .hasMessageContaining("fk_fraud_rules_current_version");
        assertThatThrownBy(() -> service.update("UPDATE fraud_rules SET enabled = NOT enabled"))
                .hasMessageContaining("fk_fraud_rules_current_version");
        assertThatThrownBy(() -> database.asOwner().update("INSERT INTO fraud_ruleset VALUES (2, 1, now())"))
                .hasMessageContaining("ck_fraud_ruleset_single_row");
    }

    @ParameterizedTest
    @CsvSource({
            "fraud_service,payment_db", "fraud_service,ledger_db", "fraud_service,account_db",
            "fraud_service,notification_db", "fraud_owner,ledger_db", "payment_service,fraud_db",
            "ledger_service,fraud_db", "notification_service,fraud_db", "account_service,fraud_db"
    })
    void servicesCannotConnectToEachOthersDatabases(String user, String other) {
        JdbcTemplate connection = database.connect(user, other);

        assertThatThrownBy(() -> connection.execute("SELECT 1")).rootCause()
                .hasMessageContaining("permission denied for database");
    }

    private UUID assess(UUID paymentId, int score, String level, String decision, boolean hard) {
        UUID id = UUID.randomUUID();
        service.update("""
                INSERT INTO risk_assessments (id, payment_id, source_account_id, destination_account_id, amount,
                    currency, request_fingerprint, risk_score, risk_level, decision, hard_blocked, explanation,
                    ruleset_version, assessment_timestamp, correlation_id)
                VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), 10, 'USD', repeat('a', 64), ?, ?, ?, ?, 'test',
                    1, now(), 'test')
                """, id, paymentId, score, level, decision, hard);
        return id;
    }

    private void result(UUID assessment, String rule, boolean triggered, int points) {
        service.update("""
                INSERT INTO risk_assessment_results (id, assessment_id, rule_code, rule_version, triggered,
                    risk_points, evaluated_value, configured_threshold, explanation)
                VALUES (gen_random_uuid(), ?, ?, 1, ?, ?, 1, 1, 'test')
                """, assessment, rule, triggered, points);
    }

    /** @param at an SQL expression */
    private void activity(String outcome, String at, boolean qualifying) {
        service.update("INSERT INTO payment_activity (payment_id, source_account_id, destination_account_id, amount, "
                + "currency, outcome, outcome_at, qualifying_failure) VALUES (?, gen_random_uuid(), "
                + "gen_random_uuid(), 10, 'USD', ?, " + at + ", ?)", payment, outcome, qualifying);
    }
}
