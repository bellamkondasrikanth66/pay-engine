package com.payengine.payment.payment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.LedgerOperation;
import com.payengine.payment.workflow.References;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

/** A customer's request to move money, and how far it has come. */
@Entity
@Table(name = "payments")
public class Payment extends LedgerOperation {

    @Column(nullable = false, updatable = false)
    private String paymentReference;

    @Column(nullable = false, updatable = false)
    private UUID sourceAccountId;

    @Column(nullable = false, updatable = false)
    private UUID destinationAccountId;

    @Column(updatable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    private UUID ledgerTransactionId;

    /** Null until the payment has been screened. */
    @Embedded
    private FraudAssessment fraudAssessment;

    /** Null unless an operator approved the payment after the fraud service asked for a review. */
    @Embedded
    private FraudApproval fraudApproval;

    /** Null unless the Simulation Lab asked for a failure. */
    @Enumerated(EnumType.STRING)
    @Column(updatable = false)
    private ControlledFailure controlledFailure;

    /** Only ever added to. It is saved with the payment, so the two cannot disagree. */
    @OneToMany(mappedBy = "payment", cascade = CascadeType.PERSIST)
    private List<PaymentStatusChange> history = new ArrayList<>();

    protected Payment() {
    }

    Payment(UUID sourceAccountId, UUID destinationAccountId, Money amount, Currency currency, String description,
            ControlledFailure controlledFailure, Lease lease, Cause cause, String traceParent) {
        super("payment-", amount, currency, lease, cause.at(), traceParent);
        this.paymentReference = References.generate("PAY");
        this.sourceAccountId = sourceAccountId;
        this.destinationAccountId = destinationAccountId;
        this.description = description;
        this.controlledFailure = controlledFailure;
        this.status = PaymentStatus.INITIATED;
        history.add(new PaymentStatusChange(this, null, status, cause));
    }

    /** Whether the Simulation Lab asked for a failure, so nobody has to worry about its consequences. */
    public boolean hasControlledFailure() {
        return controlledFailure != null;
    }

    /** Whether an operator has let it continue. */
    public boolean isReviewed() {
        return fraudApproval != null;
    }

    /** Whether this payment has to meet the given failure now. Recovery never meets one again. */
    public boolean meets(ControlledFailure failure) {
        return controlledFailure == failure && getRetryCount() == 0;
    }

    void startValidation(Cause cause) {
        changeStatus(PaymentStatus.VALIDATING, cause);
    }

    void recordFraudAssessment(FraudAssessment assessment) {
        if (fraudAssessment != null) {
            throw new IllegalStateException("Payment " + paymentReference + " was already assessed");
        }
        fraudAssessment = assessment;
    }

    boolean isAssessed() {
        return fraudAssessment != null;
    }

    /** Whether the payment may be sent: the fraud service allowed it, or asked an operator who did. */
    boolean isApproved() {
        return fraudAssessment != null
                && (fraudAssessment.decision() == FraudDecision.ALLOW || fraudApproval != null);
    }

    /** An operator's approval is limited in time. The fraud service's own never expires. */
    boolean hasExpiredApproval(Instant now) {
        return fraudApproval != null && !fraudApproval.expiresAt().isAfter(now);
    }

    /** Stops the payment until someone has looked at it. Nothing was sent to the ledger. */
    void holdForFraudReview(Cause cause) {
        fraudApproval = null;
        closeUnsuccessfully(cause);
        changeStatus(PaymentStatus.FRAUD_REVIEW, cause);
    }

    /** Lets a held payment continue. The fraud service's decision stays what it was. */
    public void approve(PaymentApproval approval, Lease lease, Cause cause) {
        fraudApproval = new FraudApproval(approval.getId(), approval.getExpiresAt());
        resume(lease);
        changeStatus(PaymentStatus.VALIDATING, cause);
    }

    /** Has a held payment screened again that has never been assessed. */
    public void resumeScreening(Lease lease, Cause cause) {
        if (isAssessed()) {
            throw new IllegalStateException("Payment " + paymentReference + " was already assessed");
        }
        resume(lease);
        changeStatus(PaymentStatus.VALIDATING, cause);
    }

    /** Ends a held payment, which was never sent to the ledger. */
    public void decline(Cause cause) {
        closeUnsuccessfully(cause);
        changeStatus(PaymentStatus.REJECTED, cause);
    }

    public void startRefund(Cause cause) {
        changeStatus(PaymentStatus.REFUND_PENDING, cause);
    }

    public void confirmRefund(Cause cause) {
        clearFailure();
        changeStatus(PaymentStatus.REFUNDED, cause);
    }

    /** The refund ended without moving money, so the payment is still complete. */
    public void keepAfterRefund(Cause cause) {
        changeStatus(PaymentStatus.COMPLETED, cause);
    }

    public void requireRefundReview(Cause cause) {
        recordFailure(cause);
        changeStatus(PaymentStatus.MANUAL_REVIEW, cause);
    }

    private void changeStatus(PaymentStatus next, Cause cause) {
        if (!status.next().contains(next)) {
            throw new IllegalStateException(
                    "Payment " + paymentReference + " cannot change from " + status + " to " + next);
        }
        history.add(new PaymentStatusChange(this, status, next, cause));
        status = next;
        touch(cause.at());
    }

    @Override
    protected boolean isAwaitingConfirmation() {
        return status == PaymentStatus.PENDING_CONFIRMATION;
    }

    @Override
    protected boolean isSubmitted() {
        return status == PaymentStatus.PROCESSING || isAwaitingConfirmation();
    }

    @Override
    protected void recordLedgerTransaction(UUID transactionId) {
        this.ledgerTransactionId = transactionId;
    }

    @Override
    protected void moveToProcessing(Cause cause) {
        changeStatus(PaymentStatus.PROCESSING, cause);
    }

    @Override
    protected void moveToRetryScheduled(Cause cause) {
        changeStatus(PaymentStatus.RETRY_SCHEDULED, cause);
    }

    @Override
    protected void moveToPendingConfirmation(Cause cause) {
        changeStatus(PaymentStatus.PENDING_CONFIRMATION, cause);
    }

    @Override
    protected void moveToCompleted(Cause cause) {
        changeStatus(PaymentStatus.COMPLETED, cause);
    }

    @Override
    protected void moveToRejected(Cause cause) {
        changeStatus(PaymentStatus.REJECTED, cause);
    }

    @Override
    protected void moveToFailed(Cause cause) {
        changeStatus(PaymentStatus.FAILED, cause);
    }

    @Override
    protected void moveToManualReview(Cause cause) {
        changeStatus(PaymentStatus.MANUAL_REVIEW, cause);
    }

    @Override
    public UUID getPaymentId() {
        return getId();
    }

    @Override
    public UUID getRefundId() {
        return null;
    }

    @Override
    public String getReference() {
        return paymentReference;
    }

    public UUID getSourceAccountId() {
        return sourceAccountId;
    }

    public UUID getDestinationAccountId() {
        return destinationAccountId;
    }

    public String getDescription() {
        return description;
    }

    @Override
    public PaymentStatus getStatus() {
        return status;
    }

    /** Null if the payment has not been assessed. */
    public FraudAssessment getFraudAssessment() {
        return fraudAssessment;
    }

    public UUID getLedgerTransactionId() {
        return ledgerTransactionId;
    }
}
