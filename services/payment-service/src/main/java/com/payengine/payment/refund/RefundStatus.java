package com.payengine.payment.refund;

import java.util.Set;

/** The refund state machine. No other code decides which changes are allowed. */
public enum RefundStatus {
    /** Stored, and nothing else has happened yet. */
    INITIATED,
    /** A reversal request is about to be sent or has been sent. */
    PROCESSING,
    /** A temporary problem occurred before any money could move. */
    RETRY_SCHEDULED,
    /** The ledger may or may not have reversed the transfer. */
    PENDING_CONFIRMATION,
    /** The ledger confirmed the reversal. */
    COMPLETED,
    /** A business rule refused the refund, and no money moved. */
    REJECTED,
    /** A technical problem ended the refund, and it is certain that no money moved. */
    FAILED,
    /** Automatic processing could not establish the outcome. */
    MANUAL_REVIEW;

    public Set<RefundStatus> next() {
        return switch (this) {
            case INITIATED, RETRY_SCHEDULED -> Set.of(PROCESSING, FAILED);
            case PROCESSING -> Set.of(COMPLETED, REJECTED, FAILED, RETRY_SCHEDULED, PENDING_CONFIRMATION,
                    MANUAL_REVIEW);
            // Never REJECTED or FAILED: a later refusal says nothing about the unanswered request.
            case PENDING_CONFIRMATION -> Set.of(COMPLETED, MANUAL_REVIEW);
            // Only if an operator has the ledger checked and it has recorded the reversal.
            case MANUAL_REVIEW -> Set.of(COMPLETED);
            case COMPLETED, REJECTED, FAILED -> Set.of();
        };
    }
}
