package com.payengine.payment.event;

import java.util.Optional;

import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.refund.RefundStatus;

/** The facts that other services can rely on. Steps in between are not published. */
enum PaymentEventType {
    PAYMENT_INITIATED,
    PAYMENT_COMPLETED,
    PAYMENT_REJECTED,
    PAYMENT_FAILED,
    /** The outcome is open. This is neither a success nor a failure. */
    PAYMENT_PENDING_CONFIRMATION,
    PAYMENT_MANUAL_REVIEW,
    /** Held before any money could move. */
    PAYMENT_FRAUD_REVIEW,
    /** An operator let a held payment continue. No money has moved, and it may still be refused. */
    PAYMENT_REVIEW_APPROVED,
    /** An operator ended a held payment. {@code PAYMENT_REJECTED} follows, as for every rejection. */
    PAYMENT_REVIEW_REJECTED,
    REFUND_INITIATED,
    REFUND_COMPLETED,
    REFUND_REJECTED,
    /** Without the last two, a consumer would wait forever for the end of an initiated refund. */
    REFUND_FAILED,
    REFUND_MANUAL_REVIEW;

    /** Only for the payment's own progress, not for the status it gets because of a refund. */
    static Optional<PaymentEventType> of(PaymentStatus status) {
        return Optional.ofNullable(switch (status) {
            case INITIATED -> PAYMENT_INITIATED;
            case COMPLETED -> PAYMENT_COMPLETED;
            case REJECTED -> PAYMENT_REJECTED;
            case FAILED -> PAYMENT_FAILED;
            case PENDING_CONFIRMATION -> PAYMENT_PENDING_CONFIRMATION;
            case MANUAL_REVIEW -> PAYMENT_MANUAL_REVIEW;
            case FRAUD_REVIEW -> PAYMENT_FRAUD_REVIEW;
            case VALIDATING, PROCESSING, RETRY_SCHEDULED, REFUND_PENDING, REFUNDED -> null;
        });
    }

    static Optional<PaymentEventType> of(RefundStatus status) {
        return Optional.ofNullable(switch (status) {
            case INITIATED -> REFUND_INITIATED;
            case COMPLETED -> REFUND_COMPLETED;
            case REJECTED -> REFUND_REJECTED;
            case FAILED -> REFUND_FAILED;
            case MANUAL_REVIEW -> REFUND_MANUAL_REVIEW;
            case PROCESSING, RETRY_SCHEDULED, PENDING_CONFIRMATION -> null;
        });
    }
}
