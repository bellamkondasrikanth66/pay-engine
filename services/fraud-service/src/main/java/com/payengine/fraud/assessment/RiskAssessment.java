package com.payengine.fraud.assessment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.correlation.CorrelationId;
import com.payengine.fraud.rule.FraudRuleResult;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.scoring.RiskLevel;
import com.payengine.fraud.scoring.RiskScore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** The decision about one payment and everything it was based on. It never changes. */
@Entity
@Immutable
@Table(name = "risk_assessments")
class RiskAssessment {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID paymentId;

    @Column(nullable = false)
    private UUID sourceAccountId;

    @Column(nullable = false)
    private UUID destinationAccountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String currency;

    @Column(nullable = false)
    private String requestFingerprint;

    @Column(nullable = false)
    private int riskScore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskLevel riskLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskDecision decision;

    @Column(nullable = false)
    private boolean hardBlocked;

    @Column(nullable = false)
    private String explanation;

    @Column(nullable = false)
    private int rulesetVersion;

    @Column(nullable = false)
    private Instant assessmentTimestamp;

    @Column(nullable = false)
    private String correlationId;

    @OneToMany(mappedBy = "assessment", cascade = CascadeType.PERSIST)
    @OrderBy("ruleCode")
    private List<RiskAssessmentResult> results = new ArrayList<>();

    protected RiskAssessment() {
    }

    RiskAssessment(PaymentToAssess payment, RiskScore score, int rulesetVersion, List<FraudRuleResult> results,
            Instant now) {
        this.id = UUID.randomUUID();
        this.paymentId = payment.paymentId();
        this.sourceAccountId = payment.sourceAccountId();
        this.destinationAccountId = payment.destinationAccountId();
        this.amount = payment.amount();
        this.currency = payment.currency();
        this.requestFingerprint = payment.fingerprint();
        this.riskScore = score.score();
        this.riskLevel = score.level();
        this.decision = score.decision();
        this.hardBlocked = score.hardBlocked();
        this.explanation = score.explanation();
        this.rulesetVersion = rulesetVersion;
        this.assessmentTimestamp = now;
        this.correlationId = CorrelationId.current();
        results.stream()
                // The order in which @OrderBy returns them later.
                .sorted((first, second) -> first.type().name().compareTo(second.type().name()))
                .forEach(result -> this.results.add(new RiskAssessmentResult(this, result)));
    }

    boolean isFor(PaymentToAssess payment) {
        return paymentId.equals(payment.paymentId()) && requestFingerprint.equals(payment.fingerprint());
    }

    UUID getId() {
        return id;
    }

    UUID getPaymentId() {
        return paymentId;
    }

    UUID getSourceAccountId() {
        return sourceAccountId;
    }

    UUID getDestinationAccountId() {
        return destinationAccountId;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getCurrency() {
        return currency;
    }

    int getRiskScore() {
        return riskScore;
    }

    RiskLevel getRiskLevel() {
        return riskLevel;
    }

    RiskDecision getDecision() {
        return decision;
    }

    boolean isHardBlocked() {
        return hardBlocked;
    }

    String getExplanation() {
        return explanation;
    }

    int getRulesetVersion() {
        return rulesetVersion;
    }

    Instant getAssessmentTimestamp() {
        return assessmentTimestamp;
    }

    List<RiskAssessmentResult> getResults() {
        return results;
    }
}
