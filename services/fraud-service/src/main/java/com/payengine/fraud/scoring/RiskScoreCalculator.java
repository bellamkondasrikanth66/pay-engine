package com.payengine.fraud.scoring;

import java.util.List;
import java.util.stream.Collectors;

import com.payengine.fraud.rule.FraudRuleResult;

import org.springframework.stereotype.Component;

/** Adds up the points of the triggered rules. The same results always give the same score. */
@Component
public class RiskScoreCalculator {

    static final int HIGHEST_SCORE = 100;

    public RiskScore calculate(List<FraudRuleResult> results) {
        boolean hardBlocked = results.stream().anyMatch(FraudRuleResult::hardBlock);
        int points = results.stream().mapToInt(FraudRuleResult::riskPoints).sum();
        // A hard block must not end up as a review because of how many points it is worth.
        int score = hardBlocked ? HIGHEST_SCORE : Math.min(points, HIGHEST_SCORE);
        return new RiskScore(score, hardBlocked, explain(results, score, hardBlocked));
    }

    private static String explain(List<FraudRuleResult> results, int score, boolean hardBlocked) {
        RiskLevel level = RiskLevel.of(score);
        String triggered = results.stream()
                .filter(FraudRuleResult::triggered)
                .map(result -> result.type() + " (" + result.riskPoints() + ")")
                .collect(Collectors.joining(", "));
        return "Score %d is %s risk, so the decision is %s. %s%s".formatted(score, level, level.decision(),
                triggered.isEmpty() ? "No rule was triggered." : "Triggered rules: " + triggered + ".",
                hardBlocked ? " A hard limit blocks the payment regardless of its points." : "");
    }
}
