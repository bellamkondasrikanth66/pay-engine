package com.payengine.payment.client;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The parts of a fraud service response that payments need. A decision or level that is added
 * there later cannot be parsed, so the payment waits instead of being sent.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExternalAssessment(UUID assessmentId, UUID paymentId, Integer riskScore, RiskLevel riskLevel,
        FraudDecision decision, List<TriggeredRule> triggeredRules, Instant assessedAt) {

    public enum RiskLevel {
        LOW, MEDIUM, HIGH
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TriggeredRule(String ruleCode) {
    }

    /** Whether this is a complete assessment of the given payment. */
    boolean answers(AssessmentCommand command) {
        return command.paymentId().equals(paymentId) && assessmentId != null && decision != null
                && riskLevel != null && riskScore != null && riskScore >= 0 && riskScore <= 100
                && assessedAt != null && triggeredRules != null
                && triggeredRules.stream().allMatch(rule -> rule.ruleCode() != null
                        && rule.ruleCode().matches("[A-Z_]{1,50}"));
    }
}
