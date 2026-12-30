package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.payengine.fraud.rule.ActivityQuery.Metric;
import com.payengine.fraud.rule.FraudRuleConfiguration.AmountThreshold;
import com.payengine.fraud.rule.FraudRuleConfiguration.AttemptLimit;
import com.payengine.fraud.rule.FraudRuleConfiguration.BeneficiaryLimit;
import com.payengine.fraud.rule.FraudRuleConfiguration.FailureLimit;
import com.payengine.fraud.rule.FraudRuleConfiguration.VolumeLimit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.payengine.fraud.rule.FraudRuleType.EXCESSIVE_PAYMENT_VELOCITY;
import static com.payengine.fraud.rule.FraudRuleType.HARD_TRANSACTION_LIMIT;
import static com.payengine.fraud.rule.FraudRuleType.HIGH_ROLLING_VOLUME;
import static com.payengine.fraud.rule.FraudRuleType.HIGH_TRANSACTION_AMOUNT;
import static com.payengine.fraud.rule.FraudRuleType.MULTIPLE_BENEFICIARIES;
import static com.payengine.fraud.rule.FraudRuleType.REPEATED_PAYMENT_FAILURES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FraudRuleEngineTest {

    private static final ConfiguredRule HIGH_AMOUNT =
            new ConfiguredRule(HIGH_TRANSACTION_AMOUNT, 7, new AmountThreshold(new BigDecimal("5000.00")), 50, false);

    private static final ConfiguredRule HARD_LIMIT =
            new ConfiguredRule(HARD_TRANSACTION_LIMIT, 1, new AmountThreshold(new BigDecimal("10000.00")), 100, true);

    private static final ConfiguredRule VELOCITY =
            new ConfiguredRule(EXCESSIVE_PAYMENT_VELOCITY, 1, new AttemptLimit(5, 60), 50, false);

    private static final ConfiguredRule VOLUME = new ConfiguredRule(HIGH_ROLLING_VOLUME, 1,
            new VolumeLimit(new BigDecimal("15000.00"), 86_400), 50, false);

    private static final ConfiguredRule BENEFICIARIES =
            new ConfiguredRule(MULTIPLE_BENEFICIARIES, 1, new BeneficiaryLimit(5, 600), 40, false);

    private static final ConfiguredRule FAILURES =
            new ConfiguredRule(REPEATED_PAYMENT_FAILURES, 1, new FailureLimit(3, 600), 40, false);

    private final FraudRuleEngine engine = TestRules.engine();

    @ParameterizedTest
    @CsvSource({"0.01,false", "4999.99,false", "5000.00,true", "5000.01,true", "99999999999999999.99,true"})
    void highAmountStartsAtItsThreshold(String amount, boolean triggered) {
        assertThat(evaluate(HIGH_AMOUNT, amount, 0).triggered()).isEqualTo(triggered);
    }

    @ParameterizedTest
    @CsvSource({"9999.99,false", "10000.00,true", "10000.01,true"})
    void hardLimitBlocksFromItsThreshold(String amount, boolean blocked) {
        FraudRuleResult result = evaluate(HARD_LIMIT, amount, 0);

        assertThat(result.triggered()).isEqualTo(blocked);
        assertThat(result.hardBlock()).isEqualTo(blocked);
    }

    @ParameterizedTest
    @CsvSource({"0,1,false", "4,5,false", "5,6,true", "50,51,true"})
    void velocityIncludesTheCurrentAttemptAndAllowsTheMaximum(int earlier, String counted, boolean triggered) {
        FraudRuleResult result = evaluate(VELOCITY, "10.00", earlier);

        assertThat(result.triggered()).isEqualTo(triggered);
        assertThat(result.evaluatedValue()).isEqualByComparingTo(counted);
        assertThat(result.configuredThreshold()).isEqualByComparingTo("5");
    }

    @ParameterizedTest
    @CsvSource({"14899.99,false", "14900.00,false", "14900.01,true"})
    void volumeIncludesTheCurrentAmountAndAllowsTheMaximum(String earlier, boolean triggered) {
        FraudRuleResult result = engine.evaluate(new RuleSet(1, List.of(VOLUME)), new FraudEvaluationContext(
                new BigDecimal("100.00"), activity(new BigDecimal(earlier), VOLUME))).getFirst();

        assertThat(result.triggered()).isEqualTo(triggered);
        assertThat(result.evaluatedValue()).isEqualByComparingTo(new BigDecimal(earlier).add(new BigDecimal("100")));
    }

    @ParameterizedTest
    @CsvSource({"0,false", "4,false", "5,true"})
    void beneficiariesIncludeTheCurrentOneAndAllowTheMaximum(int others, boolean triggered) {
        assertThat(evaluate(BENEFICIARIES, "10.00", others).triggered()).isEqualTo(triggered);
    }

    @ParameterizedTest
    @CsvSource({"0,false", "2,false", "3,true", "4,true"})
    void failuresStartAtTheMinimum(int failures, boolean triggered) {
        assertThat(evaluate(FAILURES, "10.00", failures).triggered()).isEqualTo(triggered);
    }

    @Test
    void reportsEveryEnabledRuleWithItsVersionAndOnlyTriggeredOnesHavePoints() {
        List<FraudRuleResult> results = evaluateAll("6000.00", 0, HARD_LIMIT, VELOCITY, HIGH_AMOUNT);

        // In a fixed order, whatever order they were configured in.
        assertThat(results).extracting(FraudRuleResult::type)
                .containsExactly(HIGH_TRANSACTION_AMOUNT, HARD_TRANSACTION_LIMIT, EXCESSIVE_PAYMENT_VELOCITY);
        assertThat(results).extracting(FraudRuleResult::riskPoints).containsExactly(50, 0, 0);
        assertThat(results).extracting(FraudRuleResult::ruleVersion).containsExactly(7, 1, 1);
        assertThat(results.getFirst().explanation()).isEqualTo("The amount of $6000.00 reaches $5000.00.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"5000", "5000.0", "5E+3"})
    void showsAmountsInTheSameWayHoweverTheThresholdWasWritten(String threshold) {
        ConfiguredRule rule = new ConfiguredRule(HIGH_TRANSACTION_AMOUNT, 1,
                new AmountThreshold(new BigDecimal(threshold)), 50, false);

        assertThat(evaluateAll("6000.00", 0, rule).getFirst().explanation())
                .isEqualTo("The amount of $6000.00 reaches $5000.00.");
    }

    @Test
    void ignoresRulesThatAreNotInTheSet() {
        assertThat(evaluateAll("20000.00", 100)).isEmpty();
        assertThat(evaluateAll("20000.00", 100, VELOCITY)).hasSize(1);
    }

    @Test
    void sameInputAlwaysGivesTheSameResults() {
        ConfiguredRule[] all = {HIGH_AMOUNT, HARD_LIMIT, VELOCITY, VOLUME, BENEFICIARIES, FAILURES};
        List<FraudRuleResult> first = evaluateAll("7500.00", 5, all);

        for (int i = 0; i < 100; i++) {
            assertThat(evaluateAll("7500.00", 5, all)).isEqualTo(first);
        }
        assertThat(first).hasSize(6);
    }

    @Test
    void asksOnlyForWhatTheEnabledRulesNeed() {
        assertThat(engine.requiredActivity(new RuleSet(1, List.of(HIGH_AMOUNT, HARD_LIMIT)))).isEmpty();
        assertThat(engine.requiredActivity(new RuleSet(1, List.of(HIGH_AMOUNT, VELOCITY, FAILURES))))
                .containsExactlyInAnyOrder(new ActivityQuery(Metric.ATTEMPTS, Duration.ofSeconds(60)),
                        new ActivityQuery(Metric.QUALIFYING_FAILURES, Duration.ofSeconds(600)));
    }

    @Test
    void startsOnlyWithExactlyOneImplementationOfEachRule() {
        assertThatThrownBy(() -> new FraudRuleEngine(List.of(new PaymentVelocityRule())))
                .hasMessageStartingWith("There is no implementation of");
        assertThatThrownBy(() -> new FraudRuleEngine(List.of(new PaymentVelocityRule(), new PaymentVelocityRule())))
                .hasMessage("There are two implementations of EXCESSIVE_PAYMENT_VELOCITY");
    }

    /** @param earlier the answer to whatever the rule asks about the past */
    private FraudRuleResult evaluate(ConfiguredRule rule, String amount, int earlier) {
        return evaluateAll(amount, earlier, rule).getFirst();
    }

    private List<FraudRuleResult> evaluateAll(String amount, int earlier, ConfiguredRule... rules) {
        return engine.evaluate(new RuleSet(1, Arrays.asList(rules)),
                new FraudEvaluationContext(new BigDecimal(amount), activity(BigDecimal.valueOf(earlier), rules)));
    }

    private Map<ActivityQuery, BigDecimal> activity(BigDecimal value, ConfiguredRule... rules) {
        return engine.requiredActivity(new RuleSet(1, Arrays.asList(rules))).stream()
                .collect(Collectors.toMap(query -> query, query -> value));
    }
}
