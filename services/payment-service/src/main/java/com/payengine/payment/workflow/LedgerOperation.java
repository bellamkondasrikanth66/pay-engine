package com.payengine.payment.workflow;

import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;

/**
 * Durable state of something that needs exactly one ledger transaction: a payment or a
 * refund. It holds everything needed to continue after a crash, including the identifiers
 * that make the ledger recognise a repeated request.
 *
 * <p>Unfinished work is always either leased to one worker or due at a certain time.
 */
@MappedSuperclass
public abstract class LedgerOperation {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    private Money amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Currency currency;

    @Column(nullable = false, updatable = false)
    private UUID ledgerReferenceId;

    @Column(nullable = false, updatable = false)
    private String ledgerIdempotencyKey;

    private String failureCode;

    private String failureReason;

    @Column(nullable = false)
    private int retryCount;

    private Instant nextRetryAt;

    private UUID leaseOwner;

    private Instant leaseExpiresAt;

    /** When the latest ledger request without a known outcome was sent. */
    private Instant unconfirmedSubmissionAt;

    @Column(nullable = false, updatable = false)
    private String correlationId;

    /** The span that requested it, or null if that was not recorded. */
    @Column(updatable = false)
    private String traceParent;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant completedAt;

    @Version
    private Long version;

    protected LedgerOperation() {
    }

    protected LedgerOperation(String keyPrefix, Money amount, Currency currency, Lease lease, Instant now,
            String traceParent) {
        this.id = UUID.randomUUID();
        this.amount = amount;
        this.currency = currency;
        this.ledgerReferenceId = UUID.randomUUID();
        this.ledgerIdempotencyKey = keyPrefix + id;
        this.leaseOwner = lease.owner();
        this.leaseExpiresAt = lease.expiresAt();
        this.correlationId = CorrelationId.current();
        this.traceParent = traceParent;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Records that a request is about to be sent. From here on, a crash leaves the outcome unknown. */
    void startSubmission(Cause cause) {
        if (!isAwaitingConfirmation()) {
            moveToProcessing(cause);
        }
        unconfirmedSubmissionAt = cause.at();
        updatedAt = cause.at();
    }

    /** The latest request had no effect, so only an earlier one, if any, may still take effect. */
    void discardLatestSubmission(Instant earlierUnconfirmedSubmission) {
        unconfirmedSubmissionAt = earlierUnconfirmedSubmission;
    }

    void complete(UUID ledgerTransactionId, Cause cause) {
        close(cause);
        unconfirmedSubmissionAt = null;
        completedAt = cause.at();
        clearFailure();
        recordLedgerTransaction(ledgerTransactionId);
        moveToCompleted(cause);
    }

    void reject(Cause cause) {
        closeUnsuccessfully(cause);
        moveToRejected(cause);
    }

    void fail(Cause cause) {
        closeUnsuccessfully(cause);
        moveToFailed(cause);
    }

    void requireReview(Cause cause) {
        closeUnsuccessfully(cause);
        moveToManualReview(cause);
    }

    /** Only for work that certainly had no effect on the ledger. */
    void scheduleRetry(Instant dueAt, Cause cause) {
        release(dueAt, cause);
        moveToRetryScheduled(cause);
    }

    /** For work that may have taken effect in the ledger. */
    void awaitConfirmation(Instant dueAt, Cause cause) {
        release(dueAt, cause);
        if (!isAwaitingConfirmation()) {
            moveToPendingConfirmation(cause);
        }
    }

    /** Takes over a request whose sender disappeared, without giving up the lease. */
    void assumeSubmitted(Cause cause) {
        updatedAt = cause.at();
        moveToPendingConfirmation(cause);
    }

    protected void touch(Instant now) {
        updatedAt = now;
    }

    protected void recordFailure(Cause cause) {
        failureCode = cause.code();
        failureReason = cause.description();
    }

    protected void clearFailure() {
        failureCode = null;
        failureReason = null;
    }

    /** Starts automatic processing again, with all its attempts, for work that was never sent. */
    protected void resume(Lease lease) {
        if (unconfirmedSubmissionAt != null) {
            throw new IllegalStateException(getReference() + " may already have taken effect");
        }
        clearFailure();
        retryCount = 0;
        leaseOwner = lease.owner();
        leaseExpiresAt = lease.expiresAt();
    }

    /** Ends automatic processing without a confirmed ledger transaction. */
    protected void closeUnsuccessfully(Cause cause) {
        close(cause);
        recordFailure(cause);
    }

    private void close(Cause cause) {
        release(null, cause);
    }

    private void release(Instant dueAt, Cause cause) {
        leaseOwner = null;
        leaseExpiresAt = null;
        nextRetryAt = dueAt;
        updatedAt = cause.at();
    }

    /** A ledger request may have been sent, and its outcome is not known. */
    protected abstract boolean isAwaitingConfirmation();

    /** A ledger request was started, whether or not anyone is still waiting for the answer. */
    protected abstract boolean isSubmitted();

    protected abstract void recordLedgerTransaction(UUID ledgerTransactionId);

    protected abstract void moveToProcessing(Cause cause);

    protected abstract void moveToRetryScheduled(Cause cause);

    protected abstract void moveToPendingConfirmation(Cause cause);

    protected abstract void moveToCompleted(Cause cause);

    protected abstract void moveToRejected(Cause cause);

    protected abstract void moveToFailed(Cause cause);

    protected abstract void moveToManualReview(Cause cause);

    /** The payment whose history this work belongs to. */
    public abstract UUID getPaymentId();

    /** Null for the payment itself. */
    public abstract UUID getRefundId();

    /** The reference that clients see. */
    public abstract String getReference();

    public abstract Enum<?> getStatus();

    boolean isLeasedTo(UUID owner) {
        return owner.equals(leaseOwner);
    }

    public UUID getId() {
        return id;
    }

    public Money getAmount() {
        return amount;
    }

    public Currency getCurrency() {
        return currency;
    }

    public UUID getLedgerReferenceId() {
        return ledgerReferenceId;
    }

    public String getLedgerIdempotencyKey() {
        return ledgerIdempotencyKey;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public String getFailureReason() {
        return failureReason;
    }

    /** Whether the first attempt was not enough. */
    public boolean isRecovered() {
        return retryCount > 0;
    }

    /** How often recovery has continued this work. */
    protected int getRetryCount() {
        return retryCount;
    }

    Instant getUnconfirmedSubmissionAt() {
        return unconfirmedSubmissionAt;
    }

    String getCorrelationId() {
        return correlationId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
