package com.payengine.payment.refund;

import java.util.UUID;

import com.payengine.payment.payment.Payment;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.LedgerOperation;
import com.payengine.payment.workflow.References;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * An attempt to return a payment's full amount. Its final status and the payment's status
 * always change in the same transaction.
 */
@Entity
@Table(name = "refunds")
public class Refund extends LedgerOperation {

    @Column(nullable = false, updatable = false)
    private String refundReference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", updatable = false)
    private Payment payment;

    @Column(nullable = false, updatable = false)
    private UUID originalLedgerTransactionId;

    @Column(nullable = false, updatable = false)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RefundStatus status;

    private UUID ledgerReversalId;

    protected Refund() {
    }

    Refund(Payment payment, String reason, Lease lease, Cause cause, String traceParent) {
        super("refund-", payment.getAmount(), payment.getCurrency(), lease, cause.at(), traceParent);
        this.refundReference = References.generate("REF");
        this.payment = payment;
        this.originalLedgerTransactionId = payment.getLedgerTransactionId();
        this.reason = reason;
        this.status = RefundStatus.INITIATED;
        payment.startRefund(cause);
    }

    private void changeStatus(RefundStatus next, Cause cause) {
        if (!status.next().contains(next)) {
            throw new IllegalStateException(
                    "Refund " + refundReference + " cannot change from " + status + " to " + next);
        }
        status = next;
        touch(cause.at());
    }

    @Override
    protected boolean isAwaitingConfirmation() {
        return status == RefundStatus.PENDING_CONFIRMATION;
    }

    @Override
    protected boolean isSubmitted() {
        return status == RefundStatus.PROCESSING || isAwaitingConfirmation();
    }

    @Override
    protected void recordLedgerTransaction(UUID transactionId) {
        this.ledgerReversalId = transactionId;
    }

    @Override
    protected void moveToProcessing(Cause cause) {
        changeStatus(RefundStatus.PROCESSING, cause);
    }

    @Override
    protected void moveToRetryScheduled(Cause cause) {
        changeStatus(RefundStatus.RETRY_SCHEDULED, cause);
    }

    @Override
    protected void moveToPendingConfirmation(Cause cause) {
        changeStatus(RefundStatus.PENDING_CONFIRMATION, cause);
    }

    @Override
    protected void moveToCompleted(Cause cause) {
        changeStatus(RefundStatus.COMPLETED, cause);
        payment.confirmRefund(describe(cause, "completed"));
    }

    @Override
    protected void moveToRejected(Cause cause) {
        changeStatus(RefundStatus.REJECTED, cause);
        payment.keepAfterRefund(describe(cause, "was rejected"));
    }

    @Override
    protected void moveToFailed(Cause cause) {
        changeStatus(RefundStatus.FAILED, cause);
        payment.keepAfterRefund(describe(cause, "failed"));
    }

    @Override
    protected void moveToManualReview(Cause cause) {
        changeStatus(RefundStatus.MANUAL_REVIEW, cause);
        payment.requireRefundReview(describe(cause, "needs review"));
    }

    private Cause describe(Cause cause, String result) {
        return new Cause(cause.at(), cause.correlationId(), cause.code(),
                "Refund " + refundReference + " " + result + ". " + cause.description());
    }

    @Override
    public UUID getPaymentId() {
        return payment.getId();
    }

    @Override
    public UUID getRefundId() {
        return getId();
    }

    @Override
    public String getReference() {
        return refundReference;
    }

    public Payment getPayment() {
        return payment;
    }

    public UUID getOriginalLedgerTransactionId() {
        return originalLedgerTransactionId;
    }

    public UUID getLedgerReversalId() {
        return ledgerReversalId;
    }

    String getReason() {
        return reason;
    }

    @Override
    public RefundStatus getStatus() {
        return status;
    }
}
