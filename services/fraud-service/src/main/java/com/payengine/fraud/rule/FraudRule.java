package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * One way to recognise a suspicious payment. A rule is a Spring bean without state. Its
 * thresholds, points and whether it is enabled come from the database.
 */
interface FraudRule<C extends FraudRuleConfiguration> {

    FraudRuleType type();

    Class<C> configurationType();

    /** What the rule needs to know about earlier payments, if anything. */
    default Optional<ActivityQuery> requiredActivity(C configuration) {
        return Optional.empty();
    }

    Finding evaluate(C configuration, FraudEvaluationContext context);

    /**
     * @param value what the rule measured
     * @param threshold what it was compared with
     * @param explanation for analysts, not for customers
     */
    record Finding(boolean triggered, BigDecimal value, BigDecimal threshold, String explanation) {
    }
}
