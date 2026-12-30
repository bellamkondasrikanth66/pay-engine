package com.payengine.fraud.summary;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import io.swagger.v3.oas.annotations.media.Schema;

/** Every assessment has exactly one decision, so the three counts add up to the total. */
record FraudSummaryResponse(
        long totalAssessments,
        long allowedPayments,
        long blockedPayments,
        long reviewPayments,
        @Schema(description = "Null if nothing was assessed", example = "12.50", nullable = true)
        BigDecimal averageRiskScore,
        long highRiskPayments,
        @Schema(description = "Sum of the amounts of blocked payments. This is what was attempted. It is not a "
                + "measure of prevented losses", example = "12000.00") BigDecimal attemptedAmountBlocked,
        @Schema(description = "Sum of the amounts of payments that were held for review", example = "6000.00")
        BigDecimal attemptedAmountHeld,
        String currency,
        @Schema(description = "Rules that were triggered at least once, most often first") List<RuleCount>
        mostTriggeredRules,
        @Schema(description = "Percentage of assessments with each decision. All are zero if nothing was assessed")
        Map<RiskDecision, BigDecimal> decisionDistribution) {

    record RuleCount(FraudRuleType ruleCode, long triggered) {
    }
}
