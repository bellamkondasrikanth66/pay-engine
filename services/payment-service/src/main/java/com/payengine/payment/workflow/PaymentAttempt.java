package com.payengine.payment.workflow;

import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.client.CallOutcome;
import com.payengine.payment.client.ServiceResult;
import com.payengine.payment.workflow.ServiceCall.OperationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** One finished call to another service on behalf of a payment or its refund. */
@Entity
@Immutable
@Table(name = "payment_attempts")
class PaymentAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private UUID paymentId;

    private UUID refundId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OperationType operationType;

    @Column(nullable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CallOutcome outcome;

    private Integer responseStatus;

    private String errorCode;

    @Column(nullable = false)
    private long durationMs;

    @Column(nullable = false)
    private Instant startedAt;

    @Column(nullable = false)
    private Instant finishedAt;

    protected PaymentAttempt() {
    }

    PaymentAttempt(LedgerOperation work, int attemptNumber, ServiceCall<?> call) {
        ServiceResult<?> result = call.result();
        this.paymentId = work.getPaymentId();
        this.refundId = work.getRefundId();
        this.operationType = call.operation();
        this.attemptNumber = attemptNumber;
        this.outcome = result.outcome();
        this.responseStatus = result.httpStatus();
        this.errorCode = result.errorCode();
        this.durationMs = call.durationMs();
        this.startedAt = call.startedAt();
        this.finishedAt = call.finishedAt();
    }
}
