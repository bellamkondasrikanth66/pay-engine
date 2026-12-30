package com.payengine.fraud.scoring;

/** Divides the scores from 0 to 100 into three bands, each with its own decision. */
public enum RiskLevel {
    LOW(0, RiskDecision.ALLOW),
    MEDIUM(40, RiskDecision.REVIEW),
    HIGH(80, RiskDecision.BLOCK);

    private final int lowestScore;

    private final RiskDecision decision;

    RiskLevel(int lowestScore, RiskDecision decision) {
        this.lowestScore = lowestScore;
        this.decision = decision;
    }

    static RiskLevel of(int score) {
        if (score >= HIGH.lowestScore) {
            return HIGH;
        }
        return score >= MEDIUM.lowestScore ? MEDIUM : LOW;
    }

    public RiskDecision decision() {
        return decision;
    }
}
