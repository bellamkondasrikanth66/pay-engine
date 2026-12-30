package com.payengine.fraud.rule;

/** One version of a rule, ready to be evaluated. */
public record ConfiguredRule(FraudRuleType type, int version, FraudRuleConfiguration configuration, int riskPoints,
        boolean hardBlock) {
}
