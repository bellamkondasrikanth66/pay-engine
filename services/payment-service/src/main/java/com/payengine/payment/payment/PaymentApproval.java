package com.payengine.payment.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * An operator's permission to send one payment for a limited time. It repeats every detail of
 * the payment, and the database accepts it for no other payment and no other details.
 */
@Entity
@Immutable
@Table(name = "payment_approvals")
public class PaymentApproval {

    /** The ID of the operator's action. */
    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID paymentId;

    @Column(nullable = false)
    private UUID fraudAssessmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FraudDecision fraudDecision;

    @Column(nullable = false)
    private UUID sourceAccountId;

    @Column(nullable = false)
    private UUID destinationAccountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private Money amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Currency currency;

    @Column(nullable = false)
    private UUID ledgerReferenceId;

    @Column(nullable = false)
    private String operator;

    @Column(nullable = false)
    private Instant approvedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    protected PaymentApproval() {
    }

    public PaymentApproval(UUID actionId, Payment payment, String operator, Instant approvedAt, Duration validity) {
        this.id = actionId;
        this.paymentId = payment.getId();
        this.fraudAssessmentId = payment.getFraudAssessment().assessmentId();
        this.fraudDecision = payment.getFraudAssessment().decision();
        this.sourceAccountId = payment.getSourceAccountId();
        this.destinationAccountId = payment.getDestinationAccountId();
        this.amount = payment.getAmount();
        this.currency = payment.getCurrency();
        this.ledgerReferenceId = payment.getLedgerReferenceId();
        this.operator = operator;
        this.approvedAt = approvedAt;
        this.expiresAt = approvedAt.plus(validity);
    }

    public UUID getId() {
        return id;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public UUID getFraudAssessmentId() {
        return fraudAssessmentId;
    }

    public String getOperator() {
        return operator;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
