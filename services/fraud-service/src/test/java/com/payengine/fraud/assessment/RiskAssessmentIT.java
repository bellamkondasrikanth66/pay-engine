package com.payengine.fraud.assessment;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.fraud.support.Concurrently;
import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.FraudTestClient.Response;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.fraud.support.FraudTestClient.body;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class RiskAssessmentIT {

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private FraudDatabase database;

    @Autowired
    private MutableClock clock;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private Workspaces workspaces;

    private final UUID payment = UUID.randomUUID();

    private final UUID source = UUID.randomUUID();

    private final UUID destination = UUID.randomUUID();

    @AfterEach
    void repair() {
        database.stopFailing();
    }

    @Test
    void velocityCountsOnlyThePaymentsOfTheSameWorkspace() {
        UUID elsewhere = UUID.randomUUID();
        workspaces.register(elsewhere);
        UUID busy = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            recordAttempt(elsewhere, source);
            recordAttempt(WorkspaceContext.DEVELOPMENT, busy);
        }

        fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
        fraud.assess(busy, destination, "10.00").assertDecision(50, "REVIEW", "EXCESSIVE_PAYMENT_VELOCITY");
    }

    @Test
    void allowsOrdinaryPaymentAndExplainsEveryRule() {
        Response assessment = fraud.assess(body(payment, source, destination, "250.00"))
                .assertDecision(0, "ALLOW");

        assertThat(assessment.<String>get("$.paymentId")).isEqualTo(payment.toString());
        assertThat(assessment.<String>get("$.riskLevel")).isEqualTo("LOW");
        assertThat(assessment.<String>get("$.assessedAt")).isEqualTo(clock.instant().toString());
        Response details = fraud.read("/api/v1/fraud/assessments/" + assessment.get("$.assessmentId")).assertOk();
        assertThat(details.<List<String>>get("$.results[*].ruleCode")).containsExactly(
                "EXCESSIVE_PAYMENT_VELOCITY", "HARD_TRANSACTION_LIMIT", "HIGH_ROLLING_VOLUME",
                "HIGH_TRANSACTION_AMOUNT", "MULTIPLE_BENEFICIARIES", "REPEATED_PAYMENT_FAILURES");
        assertThat(details.<List<Boolean>>get("$.results[*].triggered")).containsOnly(false);
        assertThat(details.<String>get("$.explanation"))
                .isEqualTo("Score 0 is LOW risk, so the decision is ALLOW. No rule was triggered.");
        assertThat(fraud.read("/api/v1/fraud/payments/" + payment + "/assessment").body()).isEqualTo(details.body());
        assertThat(database.count("fraud_alerts", "payment_id = ?", payment)).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "4999.99,   0,ALLOW,  LOW,    false",
            "5000.00,  50,REVIEW, MEDIUM, false",
            "9999.99,  50,REVIEW, MEDIUM, false",
            "10000.00,100,BLOCK,  HIGH,   true",
            "12000.00,100,BLOCK,  HIGH,   true"
    })
    void amountDecidesAtItsExactThresholds(String amount, int score, String decision, String level, boolean hard) {
        Response assessment = fraud.assess(body(payment, source, destination, amount)).assertOk();

        assertThat(assessment.<Integer>get("$.riskScore")).isEqualTo(score);
        assertThat(assessment.<String>get("$.decision")).isEqualTo(decision);
        assertThat(assessment.<String>get("$.riskLevel")).isEqualTo(level);
        Response details = fraud.read("/api/v1/fraud/payments/" + payment + "/assessment");
        assertThat(details.<Boolean>get("$.hardBlocked")).isEqualTo(hard);
        assertThat(database.count("fraud_alerts", "payment_id = ? AND account_id = ? AND severity = ?", payment,
                source, level)).isEqualTo(decision.equals("ALLOW") ? 0 : 1);
    }

    @Test
    void fiveAttemptsWithinAMinuteAreAllowedAndTheSixthIsHeld() {
        for (int i = 0; i < 5; i++) {
            fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
            clock.advance(Duration.ofSeconds(5));
        }

        fraud.assess(source, destination, "10.00").assertDecision(50, "REVIEW", "EXCESSIVE_PAYMENT_VELOCITY");
        fraud.assess(UUID.randomUUID(), destination, "10.00").assertDecision(0, "ALLOW");
    }

    @Test
    void anAttemptLeavesTheWindowExactlyWhenItEnds() {
        for (int i = 0; i < 5; i++) {
            fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
        }

        clock.advance(Duration.ofSeconds(60).minusNanos(1_000));
        fraud.assess(source, destination, "10.00").assertDecision(50, "REVIEW", "EXCESSIVE_PAYMENT_VELOCITY");
        clock.advance(Duration.ofNanos(1_000));
        // Only the held attempt and the current one are left.
        fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
    }

    @Test
    void sixDifferentRecipientsWithinTenMinutesAreHeld() {
        for (int i = 0; i < 5; i++) {
            fraud.assess(source, "10.00").assertDecision(0, "ALLOW");
            clock.advance(Duration.ofSeconds(61));
        }
        UUID sixth = UUID.randomUUID();
        fraud.assess(source, sixth, "10.00").assertDecision(40, "REVIEW", "MULTIPLE_BENEFICIARIES");

        // The first five have left the window by now.
        clock.advance(Duration.ofMinutes(10).minusSeconds(61));
        fraud.assess(source, sixth, "10.00").assertDecision(0, "ALLOW");
    }

    @Test
    void repeatedRecipientCountsOnce() {
        for (int i = 0; i < 8; i++) {
            fraud.assess(source, i % 2 == 0 ? destination : payment, "10.00").assertDecision(0, "ALLOW");
            clock.advance(Duration.ofSeconds(61));
        }
    }

    @Test
    void attemptedVolumeOfADayIncludesTheCurrentPayment() {
        for (int i = 0; i < 4; i++) {
            fraud.assess(source, destination, "3500.00").assertDecision(0, "ALLOW");
            clock.advance(Duration.ofHours(1));
        }

        fraud.assess(source, destination, "1000.00").assertDecision(0, "ALLOW");
        fraud.assess(source, destination, "0.01").assertDecision(50, "REVIEW", "HIGH_ROLLING_VOLUME");
        // The first payment is exactly 24 hours old now, so it no longer counts.
        clock.advance(Duration.ofHours(20));
        fraud.assess(source, destination, "3499.99").assertDecision(0, "ALLOW");
        fraud.assess(source, destination, "0.01").assertDecision(50, "REVIEW", "HIGH_ROLLING_VOLUME");
    }

    @Test
    void blockedAttemptsCountAsVolumeBecauseItIsNotSettledVolume() {
        fraud.assess(source, destination, "12000.00").assertDecision(100, "BLOCK", "HIGH_TRANSACTION_AMOUNT",
                "HARD_TRANSACTION_LIMIT");
        clock.advance(Duration.ofMinutes(5));

        fraud.assess(source, destination, "3000.01").assertDecision(50, "REVIEW", "HIGH_ROLLING_VOLUME");
    }

    @Test
    void severalRulesTogetherBlockAndTheScoreStopsAtOneHundred() {
        for (int i = 0; i < 5; i++) {
            fraud.assess(source, "4000.00");
        }

        Response sixth = fraud.assess(source, "6000.00").assertDecision(100, "BLOCK", "HIGH_TRANSACTION_AMOUNT",
                "EXCESSIVE_PAYMENT_VELOCITY", "HIGH_ROLLING_VOLUME", "MULTIPLE_BENEFICIARIES");

        assertThat(sixth.<String>get("$.riskLevel")).isEqualTo("HIGH");
        assertThat(fraud.read("/api/v1/fraud/assessments/" + sixth.get("$.assessmentId"))
                .<Boolean>get("$.hardBlocked")).isFalse();
    }

    @Test
    void repeatedRequestReturnsTheFirstAssessmentAndCountsOnce() {
        double replays = metrics.get("payengine.fraud.assessments.replayed").counter().count();
        Response first = fraud.assess(body(payment, source, destination, "10")).assertOk();

        for (int i = 0; i < 10; i++) {
            clock.advance(Duration.ofSeconds(1));
            assertThat(fraud.assess(body(payment, source, destination, "10.00")).body()).isEqualTo(first.body());
        }

        assertThat(database.count("risk_assessments", "source_account_id = ?", source)).isEqualTo(1);
        assertThat(database.count("payment_activity", "source_account_id = ?", source)).isEqualTo(1);
        fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
        assertThat(metrics.get("payengine.fraud.assessments.replayed").counter().count()).isEqualTo(replays + 10);
    }

    @Test
    void refusesOtherDetailsForAnAssessedPayment() {
        Counter conflicts = metrics.get("payengine.fraud.assessments.failed").tag("reason", "CONFLICT").counter();
        double before = conflicts.count();
        Response first = fraud.assess(body(payment, source, destination, "10.00")).assertOk();

        for (String changed : List.of(
                body(payment, source, destination, "10.01"),
                body(payment, source, UUID.randomUUID(), "10.00"),
                body(payment, UUID.randomUUID(), destination, "10.00"))) {
            fraud.assess(changed).assertProblem(409, "ASSESSMENT_CONFLICT");
        }

        assertThat(conflicts.count()).isEqualTo(before + 3);
        assertThat(fraud.assess(body(payment, source, destination, "10.00")).body()).isEqualTo(first.body());
        assertThat(database.count("payment_activity", "payment_id = ?", payment)).isEqualTo(1);
    }

    @Test
    void identicalConcurrentRequestsLeadToOneAssessment() throws Exception {
        String request = body(payment, source, destination, "6000.00");

        List<Response> responses = Concurrently.run(20, i -> fraud.assess(request));

        assertThat(responses).extracting(Response::body).containsOnly(responses.getFirst().body());
        responses.getFirst().assertDecision(50, "REVIEW", "HIGH_TRANSACTION_AMOUNT");
        assertThat(database.count("risk_assessments", "payment_id = ?", payment)).isEqualTo(1);
        assertThat(database.count("fraud_alerts", "payment_id = ?", payment)).isEqualTo(1);
        assertThat(database.count("payment_activity", "source_account_id = ?", source)).isEqualTo(1);
    }

    /** Different payers use different locks, so only the unique constraint can decide this race. */
    @Test
    void concurrentRequestsForOnePaymentWithDifferentPayersLeadToOneAssessment() throws Exception {
        List<Response> responses = Concurrently.run(8,
                i -> fraud.assess(body(payment, UUID.randomUUID(), destination, "10.00")));

        assertThat(responses).filteredOn(response -> response.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() == 409).hasSize(7);
        assertThat(database.count("risk_assessments", "payment_id = ?", payment)).isEqualTo(1);
    }

    @Test
    void concurrentPaymentsOfOneAccountCannotOverlookEachOther() throws Exception {
        List<Response> responses = Concurrently.run(20, i -> fraud.assess(source, destination, "10.00"));

        assertThat(responses).filteredOn(response -> response.get("$.decision").equals("ALLOW")).hasSize(5);
        assertThat(responses).filteredOn(response -> response.get("$.decision").equals("REVIEW")).hasSize(15);
        // Every assessment saw a different number of earlier attempts.
        assertThat(database.asOwner().queryForList("SELECT evaluated_value::integer FROM risk_assessment_results "
                + "WHERE rule_code = 'EXCESSIVE_PAYMENT_VELOCITY' AND assessment_id IN "
                + "(SELECT id FROM risk_assessments WHERE source_account_id = ?) ORDER BY 1", Integer.class, source))
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20);
    }

    @Test
    void busyAccountIsReportedAsTemporaryAndRecordsNothing() throws Exception {
        fraud.assess(source, destination, "10.00").assertOk();
        try (var connection = database.asOwner().getDataSource().getConnection();
                var statement = connection.prepareStatement(
                        "SELECT 1 FROM account_locks WHERE account_id = ? FOR UPDATE")) {
            connection.setAutoCommit(false);
            statement.setObject(1, source);
            statement.execute();

            fraud.assess(body(payment, source, destination, "10.00")).assertProblem(503, "FRAUD_SERVICE_BUSY");
            // Another account does not have to wait.
            fraud.assess(UUID.randomUUID(), "10.00").assertDecision(0, "ALLOW");
        }

        fraud.assess(body(payment, source, destination, "10.00")).assertDecision(0, "ALLOW");
        assertThat(database.count("payment_activity", "source_account_id = ?", source)).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"risk_assessment_results", "fraud_alerts", "payment_activity"})
    void storesEverythingOrNothing(String table) {
        String request = body(payment, source, destination, "6000.00");
        database.failOnInsert(table, "TRUE");

        fraud.assess(request).assertProblem(500, "INTERNAL_ERROR");

        for (String each : List.of("risk_assessments", "fraud_alerts", "payment_activity")) {
            assertThat(database.count(each, "payment_id = ?", payment)).as(each).isZero();
        }
        database.stopFailing();
        fraud.assess(request).assertDecision(50, "REVIEW", "HIGH_TRANSACTION_AMOUNT");
    }

    @Test
    void storesTheCorrelationIdOfTheRequest() {
        Response response = fraud.send(post("/internal/v1/fraud/assessments").header("X-Correlation-Id", "order-77"),
                body(payment, source, destination, "10.00"));

        assertThat(response.correlationId()).isEqualTo("order-77");
        assertThat(database.count("risk_assessments", "payment_id = ? AND correlation_id = 'order-77'", payment))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "\"USD\"           | \"EUR\"           | UNSUPPORTED_CURRENCY",
            "\"amount\": 10.00 | \"amount\": 0     | INVALID_AMOUNT",
            "\"amount\": 10.00 | \"amount\": -1    | INVALID_AMOUNT",
            "\"amount\": 10.00 | \"amount\": 1.001 | INVALID_AMOUNT",
            "\"amount\": 10.00 | \"amount\": 1e99  | INVALID_AMOUNT",
            "\"amount\": 10.00 | \"amount\": null  | INVALID_FRAUD_REQUEST",
            "\"amount\": 10.00 | \"amount\": \"x\" | INVALID_FRAUD_REQUEST",
            "\"paymentId\"     | \"payment\"       | INVALID_FRAUD_REQUEST",
            "\"currency\"      | \"assessedAt\": \"2026-01-01T00:00:00Z\", \"currency\" | INVALID_FRAUD_REQUEST"
    })
    void refusesInvalidRequests(String part, String replacement, String code) {
        fraud.assess(body(payment, source, destination, "10.00").replace(part, replacement)).assertProblem(400, code);
        assertThat(database.count("risk_assessments", "payment_id = ?", payment)).isZero();
    }

    @Test
    void refusesPaymentToTheSameAccountAndMissingBody() {
        fraud.assess(body(payment, source, source, "10.00")).assertProblem(400, "INVALID_FRAUD_REQUEST");
        fraud.assess("{").assertProblem(400, "INVALID_FRAUD_REQUEST");
    }

    @Test
    void reportsUnknownAssessments() {
        fraud.read("/api/v1/fraud/assessments/" + payment).assertProblem(404, "ASSESSMENT_NOT_FOUND");
        fraud.read("/api/v1/fraud/payments/" + payment + "/assessment").assertProblem(404, "ASSESSMENT_NOT_FOUND");
        Response invalid = fraud.read("/api/v1/fraud/assessments/1").assertProblem(400, "INVALID_FRAUD_REQUEST");
        assertThat(invalid.<List<Map<String, String>>>get("$.errors")).containsExactly(
                Map.of("field", "id", "message", "must be a valid UUID"));
    }

    private void recordAttempt(UUID workspace, UUID account) {
        database.asServiceIn(workspace).update("""
                INSERT INTO payment_activity (payment_id, source_account_id, destination_account_id, amount, currency,
                    assessed_at, qualifying_failure)
                VALUES (gen_random_uuid(), ?, ?, 10, 'USD', ?, FALSE)
                """, account, destination, Timestamp.from(clock.instant()));
    }
}
