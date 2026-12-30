package com.payengine.reconciliation.projection;

/** The payment service's refund statuses. */
public enum RefundStatus {
    INITIATED,
    PROCESSING,
    RETRY_SCHEDULED,
    PENDING_CONFIRMATION,
    COMPLETED,
    REJECTED,
    FAILED,
    MANUAL_REVIEW;

    /** Whether the refund may still end either way. */
    public boolean isOpen() {
        return this != COMPLETED && this != REJECTED && this != FAILED;
    }
}
