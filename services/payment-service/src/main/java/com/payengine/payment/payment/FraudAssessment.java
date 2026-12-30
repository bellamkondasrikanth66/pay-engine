package com.payengine.payment.payment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.client.ExternalAssessment;
import com.payengine.payment.client.ExternalAssessment.RiskLevel;
import com.payengine.payment.client.ExternalAssessment.TriggeredRule;
import com.payengine.payment.client.FraudDecision;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The stored copy of the fraud service's answer. It is set once and never changes. */
@Embeddable
public record FraudAssessment(
        @Column(name = "fraud_assessment_id") UUID assessmentId,
        @Enumerated(EnumType.STRING) @Column(name = "fraud_decision") FraudDecision decision,
        @Column(name = "fraud_risk_score") Integer riskScore,
        @Enumerated(EnumType.STRING) @Column(name = "fraud_risk_level") RiskLevel riskLevel,
        @JdbcTypeCode(SqlTypes.ARRAY) @Column(name = "fraud_triggered_rules") List<String> triggeredRules,
        @Column(name = "fraud_assessed_at") Instant assessedAt) {

    static FraudAssessment of(ExternalAssessment assessment) {
        return new FraudAssessment(assessment.assessmentId(), assessment.decision(), assessment.riskScore(),
                assessment.riskLevel(), assessment.triggeredRules().stream().map(TriggeredRule::ruleCode).toList(),
                assessment.assessedAt());
    }
}
