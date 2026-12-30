package com.payengine.payment.payment;

import java.time.Instant;

import com.payengine.payment.workflow.Cause;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** One entry of a payment's history. */
@Entity
@Immutable
@Table(name = "payment_status_history")
class PaymentStatusChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id")
    private Payment payment;

    @Enumerated(EnumType.STRING)
    private PaymentStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus newStatus;

    private String reasonCode;

    @Column(nullable = false)
    private String description;

    @Column(nullable = false)
    private String correlationId;

    @Column(nullable = false)
    private Instant occurredAt;

    protected PaymentStatusChange() {
    }

    PaymentStatusChange(Payment payment, PaymentStatus previousStatus, PaymentStatus newStatus, Cause cause) {
        this.payment = payment;
        this.previousStatus = previousStatus;
        this.newStatus = newStatus;
        this.reasonCode = cause.code();
        this.description = cause.description();
        this.correlationId = cause.correlationId();
        this.occurredAt = cause.at();
    }

    PaymentStatus getPreviousStatus() {
        return previousStatus;
    }

    PaymentStatus getNewStatus() {
        return newStatus;
    }

    String getReasonCode() {
        return reasonCode;
    }

    String getDescription() {
        return description;
    }

    String getCorrelationId() {
        return correlationId;
    }

    Instant getOccurredAt() {
        return occurredAt;
    }
}
