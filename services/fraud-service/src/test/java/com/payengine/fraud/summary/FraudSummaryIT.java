package com.payengine.fraud.summary;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.FraudTestClient.Response;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class FraudSummaryIT {

    /** A period that no other test uses, because they share the database. */
    private static final Instant START = Instant.parse("2040-01-01T00:00:00Z");

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private MutableClock clock;

    private final UUID source = UUID.randomUUID();

    private Instant present;

    @BeforeEach
    void goToThatPeriod() {
        present = clock.instant();
        clock.set(START);
    }

    @AfterEach
    void returnToThePresent() {
        clock.set(present);
    }

    @Test
    void countsDecisionsAmountsAndRules() {
        fraud.assess(source, "100.00").assertDecision(0, "ALLOW");
        fraud.assess(source, "200.00").assertDecision(0, "ALLOW");
        fraud.assess(UUID.randomUUID(), "6000.00").assertDecision(50, "REVIEW", "HIGH_TRANSACTION_AMOUNT");
        fraud.assess(UUID.randomUUID(), "12000.50").assertOk();
        clock.advance(Duration.ofHours(1));
        fraud.assess(source, "300.00").assertOk();

        Response summary = summary(START, START.plus(Duration.ofHours(1)));

        assertThat(summary.body()).contains("\"attemptedAmountBlocked\":12000.50", "\"attemptedAmountHeld\":6000.00",
                "\"averageRiskScore\":37.50");
        assertThat(summary.<Integer>get("$.totalAssessments")).isEqualTo(4);
        assertThat(summary.<Integer>get("$.allowedPayments")).isEqualTo(2);
        assertThat(summary.<Integer>get("$.reviewPayments")).isEqualTo(1);
        assertThat(summary.<Integer>get("$.blockedPayments")).isEqualTo(1);
        assertThat(summary.<Integer>get("$.highRiskPayments")).isEqualTo(1);
        assertThat(summary.<List<String>>get("$.mostTriggeredRules[*].ruleCode"))
                .containsExactly("HIGH_TRANSACTION_AMOUNT", "HARD_TRANSACTION_LIMIT");
        assertThat(summary.<List<Integer>>get("$.mostTriggeredRules[*].triggered")).containsExactly(2, 1);
        assertThat(summary.<Double>get("$.decisionDistribution.ALLOW")).isEqualTo(50.0);
        assertThat(summary.<Double>get("$.decisionDistribution.REVIEW")).isEqualTo(25.0);
        assertThat(summary.<Double>get("$.decisionDistribution.BLOCK")).isEqualTo(25.0);
        assertThat(summary(START.plus(Duration.ofHours(1)), START.plus(Duration.ofHours(2)))
                .<Integer>get("$.totalAssessments")).isEqualTo(1);
    }

    @Test
    void anEmptyPeriodHasNoAverageAndNoDivisionByZero() {
        Response summary = summary(START.plus(Duration.ofDays(400)), START.plus(Duration.ofDays(401)));

        assertThat(summary.<Integer>get("$.totalAssessments")).isZero();
        assertThat(summary.<Object>get("$.averageRiskScore")).isNull();
        assertThat(summary.<List<Object>>get("$.mostTriggeredRules")).isEmpty();
        assertThat(summary.<Double>get("$.decisionDistribution.ALLOW")).isZero();
        assertThat(summary.body()).contains("\"attemptedAmountBlocked\":0.00", "\"attemptedAmountHeld\":0.00");
    }

    @Test
    void coversEverythingWithoutAPeriod() {
        clock.advance(Duration.ofDays(30));
        fraud.assess(source, "100.00").assertOk();
        Response summary = fraud.read("/api/v1/fraud/summary").assertOk();

        assertThat(summary.<Integer>get("$.totalAssessments")).isPositive().isEqualTo(
                summary.<Integer>get("$.allowedPayments") + summary.<Integer>get("$.reviewPayments")
                        + summary.<Integer>get("$.blockedPayments"));
    }

    @Test
    void refusesInvalidPeriods() {
        fraud.read("/api/v1/fraud/summary?from=x").assertProblem(400, "INVALID_FRAUD_REQUEST");
        fraud.read("/api/v1/fraud/summary?from=" + START + "&to=" + START)
                .assertProblem(400, "INVALID_FRAUD_REQUEST");
    }

    private Response summary(Instant from, Instant to) {
        return fraud.read("/api/v1/fraud/summary?from=" + from + "&to=" + to).assertOk();
    }
}
