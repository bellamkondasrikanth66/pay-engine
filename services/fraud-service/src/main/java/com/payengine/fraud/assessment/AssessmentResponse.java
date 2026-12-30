package com.payengine.fraud.assessment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.scoring.RiskLevel;
import io.swagger.v3.oas.annotations.media.Schema;

/** What the payment service needs to continue. */
record AssessmentResponse(
        UUID assessmentId,
        UUID paymentId,
        @Schema(description = "From 0 to 100") int riskScore,
        RiskLevel riskLevel,
        RiskDecision decision,
        List<TriggeredRule> triggeredRules,
        Instant assessedAt) {

    record TriggeredRule(FraudRuleType ruleCode, int riskPoints, int ruleVersion) {
    }

    static AssessmentResponse from(RiskAssessment assessment) {
        return new AssessmentResponse(
                assessment.getId(),
                assessment.getPaymentId(),
                assessment.getRiskScore(),
                assessment.getRiskLevel(),
                assessment.getDecision(),
                assessment.getResults().stream()
                        .filter(RiskAssessmentResult::isTriggered)
                        .map(result -> new TriggeredRule(result.getRuleCode(), result.getRiskPoints(),
                                result.getRuleVersion()))
                        .toList(),
                assessment.getAssessmentTimestamp());
    }
}
