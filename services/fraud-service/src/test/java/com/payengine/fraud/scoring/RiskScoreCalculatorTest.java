package com.payengine.fraud.scoring;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import com.payengine.fraud.rule.FraudRuleResult;
import com.payengine.fraud.rule.FraudRuleType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class RiskScoreCalculatorTest {

    private final RiskScoreCalculator calculator = new RiskScoreCalculator();

    @ParameterizedTest
    @CsvSource({
            "0,LOW,ALLOW", "39,LOW,ALLOW",
            "40,MEDIUM,REVIEW", "79,MEDIUM,REVIEW",
            "80,HIGH,BLOCK", "100,HIGH,BLOCK"
    })
    void everyScoreHasOneLevelAndOneDecision(int points, RiskLevel level, RiskDecision decision) {
        RiskScore score = calculator.calculate(List.of(triggered(points, false)));

        assertThat(score.score()).isEqualTo(points);
        assertThat(score.level()).isEqualTo(level);
        assertThat(score.decision()).isEqualTo(decision);
        assertThat(score.hardBlocked()).isFalse();
    }

    @Test
    void addsUpTheTriggeredRulesAndNamesThem() {
        RiskScore score = calculator.calculate(List.of(triggered(40, false), triggered(20, false), notTriggered()));

        assertThat(score.score()).isEqualTo(60);
        assertThat(score.explanation()).isEqualTo("Score 60 is MEDIUM risk, so the decision is REVIEW. "
                + "Triggered rules: HIGH_TRANSACTION_AMOUNT (40), HIGH_TRANSACTION_AMOUNT (20).");
    }

    @Test
    void neverExceedsOneHundred() {
        assertThat(calculator.calculate(List.of(triggered(50, false), triggered(50, false), triggered(40, false)))
                .score()).isEqualTo(100);
    }

    @Test
    void hardBlockOverridesThePoints() {
        RiskScore score = calculator.calculate(List.of(triggered(10, true), notTriggered()));

        assertThat(score.score()).isEqualTo(100);
        assertThat(score.level()).isEqualTo(RiskLevel.HIGH);
        assertThat(score.decision()).isEqualTo(RiskDecision.BLOCK);
        assertThat(score.hardBlocked()).isTrue();
        assertThat(score.explanation()).endsWith("A hard limit blocks the payment regardless of its points.");
    }

    @Test
    void allowsIfNoRuleIsEnabled() {
        assertThat(calculator.calculate(List.of()).decision()).isEqualTo(RiskDecision.ALLOW);
    }

    @Test
    void longestExplanationFitsItsColumn() {
        FraudRuleResult[] all = Arrays.stream(FraudRuleType.values())
                .map(type -> new FraudRuleResult(type, 1, true, 100, true, BigDecimal.ONE, BigDecimal.ONE, ""))
                .toArray(FraudRuleResult[]::new);

        assertThat(calculator.calculate(List.of(all)).explanation()).hasSizeLessThanOrEqualTo(500);
    }

    private static FraudRuleResult triggered(int points, boolean hardBlock) {
        return new FraudRuleResult(FraudRuleType.HIGH_TRANSACTION_AMOUNT, 1, true, points, hardBlock,
                BigDecimal.TEN, BigDecimal.ONE, "");
    }

    private static FraudRuleResult notTriggered() {
        return new FraudRuleResult(FraudRuleType.HARD_TRANSACTION_LIMIT, 1, false, 0, false, BigDecimal.ONE,
                BigDecimal.TEN, "");
    }
}
