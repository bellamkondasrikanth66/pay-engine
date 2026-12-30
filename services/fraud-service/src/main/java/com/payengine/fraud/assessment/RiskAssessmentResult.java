package com.payengine.fraud.assessment;

import java.math.BigDecimal;
import java.util.UUID;

import com.payengine.fraud.rule.FraudRuleResult;
import com.payengine.fraud.rule.FraudRuleType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** What one rule contributed to an assessment. */
@Entity
@Immutable
@Table(name = "risk_assessment_results")
class RiskAssessmentResult {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assessment_id")
    private RiskAssessment assessment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FraudRuleType ruleCode;

    @Column(nullable = false)
    private int ruleVersion;

    @Column(nullable = false)
    private boolean triggered;

    @Column(nullable = false)
    private int riskPoints;

    @Column(nullable = false)
    private BigDecimal evaluatedValue;

    @Column(nullable = false)
    private BigDecimal configuredThreshold;

    @Column(nullable = false)
    private String explanation;

    protected RiskAssessmentResult() {
    }

    RiskAssessmentResult(RiskAssessment assessment, FraudRuleResult result) {
        this.id = UUID.randomUUID();
        this.assessment = assessment;
        this.ruleCode = result.type();
        this.ruleVersion = result.ruleVersion();
        this.triggered = result.triggered();
        this.riskPoints = result.riskPoints();
        this.evaluatedValue = result.evaluatedValue();
        this.configuredThreshold = result.configuredThreshold();
        this.explanation = result.explanation();
    }

    FraudRuleType getRuleCode() {
        return ruleCode;
    }

    int getRuleVersion() {
        return ruleVersion;
    }

    boolean isTriggered() {
        return triggered;
    }

    int getRiskPoints() {
        return riskPoints;
    }

    BigDecimal getEvaluatedValue() {
        return evaluatedValue;
    }

    BigDecimal getConfiguredThreshold() {
        return configuredThreshold;
    }

    String getExplanation() {
        return explanation;
    }
}
