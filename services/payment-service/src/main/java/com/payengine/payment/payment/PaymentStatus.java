package com.payengine.payment.payment;

import java.util.Set;

/** The payment state machine. No other code decides which changes are allowed. */
public enum PaymentStatus {
    /** Stored, and nothing else has happened yet. */
    INITIATED,
    /** The accounts are being checked and the payment is being screened for fraud. */
    VALIDATING,
    /** A ledger request is about to be sent or has been sent. */
    PROCESSING,
    /** A temporary problem occurred before any money could move. */
    RETRY_SCHEDULED,
    /** The ledger may or may not have moved the money. */
    PENDING_CONFIRMATION,
    /** The ledger confirmed the transfer. */
    COMPLETED,
    /** A business rule refused the payment, and no money moved. */
    REJECTED,
    /** A technical problem ended the payment, and it is certain that no money moved. */
    FAILED,
    /** The transfer is complete and a refund is being processed. */
    REFUND_PENDING,
    /** The ledger confirmed the refund. */
    REFUNDED,
    /** Automatic processing could not establish the outcome. */
    MANUAL_REVIEW,
    /** Held before anything was sent to the ledger, so it is certain that no money moved. */
    FRAUD_REVIEW;

    public Set<PaymentStatus> next() {
        return switch (this) {
            case INITIATED, RETRY_SCHEDULED -> Set.of(VALIDATING, FAILED, FRAUD_REVIEW);
            case VALIDATING -> Set.of(PROCESSING, REJECTED, RETRY_SCHEDULED, FAILED, FRAUD_REVIEW);
            case PROCESSING -> Set.of(COMPLETED, REJECTED, FAILED, RETRY_SCHEDULED, PENDING_CONFIRMATION,
                    MANUAL_REVIEW);
            // Never REJECTED or FAILED: a later refusal says nothing about the unanswered request.
            case PENDING_CONFIRMATION -> Set.of(COMPLETED, MANUAL_REVIEW);
            case COMPLETED -> Set.of(REFUND_PENDING);
            // Back to COMPLETED if the refund is refused.
            case REFUND_PENDING -> Set.of(REFUNDED, COMPLETED, MANUAL_REVIEW);
            // Only an operator can cause these two. A held payment continues or is declined, and an
            // open outcome is settled by the ledger's own record of the transfer or the refund.
            case FRAUD_REVIEW -> Set.of(VALIDATING, REJECTED);
            case MANUAL_REVIEW -> Set.of(COMPLETED, REFUNDED);
            case REJECTED, FAILED, REFUNDED -> Set.of();
        };
    }
}
