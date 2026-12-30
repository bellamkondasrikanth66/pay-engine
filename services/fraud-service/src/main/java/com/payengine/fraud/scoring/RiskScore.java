package com.payengine.fraud.scoring;

/**
 * The combined result of all rules.
 *
 * @param hardBlocked whether one rule was enough to block the payment
 * @param explanation for analysts, not for customers
 */
public record RiskScore(int score, boolean hardBlocked, String explanation) {

    public RiskLevel level() {
        return RiskLevel.of(score);
    }

    public RiskDecision decision() {
        return level().decision();
    }
}
