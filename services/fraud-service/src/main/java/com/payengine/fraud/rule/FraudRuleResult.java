package com.payengine.fraud.rule;

import java.math.BigDecimal;

/**
 * What one rule said about one payment, whether or not it was triggered.
 *
 * @param riskPoints zero if the rule was not triggered
 * @param hardBlock whether this result alone blocks the payment
 */
public record FraudRuleResult(FraudRuleType type, int ruleVersion, boolean triggered, int riskPoints,
        boolean hardBlock, BigDecimal evaluatedValue, BigDecimal configuredThreshold, String explanation) {
}
