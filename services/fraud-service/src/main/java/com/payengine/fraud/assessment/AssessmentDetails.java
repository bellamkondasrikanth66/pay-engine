package com.payengine.fraud.assessment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.scoring.RiskLevel;
import io.swagger.v3.oas.annotations.media.Schema;

/** Everything that led to a decision. */
record AssessmentDetails(
        UUID id,
        UUID paymentId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        @Schema(example = "250.00") BigDecimal amount,
        String currency,
        @Schema(description = "From 0 to 100") int riskScore,
        RiskLevel riskLevel,
        RiskDecision decision,
        @Schema(description = "Whether one rule blocked the payment regardless of its points") boolean hardBlocked,
        String explanation,
        @Schema(description = "The version of the rule set that was applied") int rulesetVersion,
        Instant assessedAt,
        @Schema(description = "Every rule that was enabled, whether or not it was triggered")
        List<RuleResult> results) {

    record RuleResult(
            FraudRuleType ruleCode,
            int ruleVersion,
            boolean triggered,
            int riskPoints,
            @Schema(description = "What the rule measured", example = "6") BigDecimal evaluatedValue,
            @Schema(description = "What it was compared with", example = "5") BigDecimal configuredThreshold,
            String explanation) {
    }

    static AssessmentDetails from(RiskAssessment assessment) {
        return new AssessmentDetails(
                assessment.getId(),
                assessment.getPaymentId(),
                assessment.getSourceAccountId(),
                assessment.getDestinationAccountId(),
                assessment.getAmount(),
                assessment.getCurrency(),
                assessment.getRiskScore(),
                assessment.getRiskLevel(),
                assessment.getDecision(),
                assessment.isHardBlocked(),
                assessment.getExplanation(),
                assessment.getRulesetVersion(),
                assessment.getAssessmentTimestamp(),
                assessment.getResults().stream()
                        .map(result -> new RuleResult(
                                result.getRuleCode(),
                                result.getRuleVersion(),
                                result.isTriggered(),
                                result.getRiskPoints(),
                                result.getEvaluatedValue(),
                                result.getConfiguredThreshold(),
                                result.getExplanation()))
                        .toList());
    }
}
