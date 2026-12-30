package com.payengine.fraud.rule;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Applies a set of configured rules to a payment. It finds the implementations through
 * Spring, so a new rule needs a new class and no change here.
 */
@Component
public class FraudRuleEngine {

    private final Map<FraudRuleType, FraudRule<?>> rules = new EnumMap<>(FraudRuleType.class);

    FraudRuleEngine(List<FraudRule<?>> implementations) {
        for (FraudRule<?> rule : implementations) {
            if (rules.put(rule.type(), rule) != null) {
                throw new IllegalStateException("There are two implementations of " + rule.type());
            }
        }
        for (FraudRuleType type : FraudRuleType.values()) {
            if (!rules.containsKey(type)) {
                throw new IllegalStateException("There is no implementation of " + type);
            }
        }
    }

    public Class<? extends FraudRuleConfiguration> configurationType(FraudRuleType type) {
        return rules.get(type).configurationType();
    }

    /** What must be known about earlier payments before {@link #evaluate} can be called. */
    public Set<ActivityQuery> requiredActivity(RuleSet ruleSet) {
        return ruleSet.rules().stream()
                .map(configured -> requiredActivity(rules.get(configured.type()), configured))
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
    }

    /** Evaluates every rule, even if an earlier one already decides the outcome. */
    public List<FraudRuleResult> evaluate(RuleSet ruleSet, FraudEvaluationContext context) {
        return ruleSet.rules().stream()
                .map(configured -> evaluate(rules.get(configured.type()), configured, context))
                .toList();
    }

    private static <C extends FraudRuleConfiguration> Optional<ActivityQuery> requiredActivity(FraudRule<C> rule,
            ConfiguredRule configured) {
        return rule.requiredActivity(rule.configurationType().cast(configured.configuration()));
    }

    private static <C extends FraudRuleConfiguration> FraudRuleResult evaluate(FraudRule<C> rule,
            ConfiguredRule configured, FraudEvaluationContext context) {
        FraudRule.Finding finding =
                rule.evaluate(rule.configurationType().cast(configured.configuration()), context);
        return new FraudRuleResult(
                configured.type(),
                configured.version(),
                finding.triggered(),
                finding.triggered() ? configured.riskPoints() : 0,
                finding.triggered() && configured.hardBlock(),
                finding.value(),
                finding.threshold(),
                finding.explanation());
    }
}
