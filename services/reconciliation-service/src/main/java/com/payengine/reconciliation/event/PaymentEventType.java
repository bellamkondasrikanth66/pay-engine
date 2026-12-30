package com.payengine.reconciliation.event;

import java.util.Arrays;
import java.util.Optional;

import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.RefundStatus;

/** The payment events this service knows, and the statuses that they stand for. */
enum PaymentEventType {
    PAYMENT_INITIATED(PaymentStatus.INITIATED, null),
    PAYMENT_COMPLETED(PaymentStatus.COMPLETED, null),
    PAYMENT_REJECTED(PaymentStatus.REJECTED, null),
    PAYMENT_FAILED(PaymentStatus.FAILED, null),
    PAYMENT_PENDING_CONFIRMATION(PaymentStatus.PENDING_CONFIRMATION, null),
    PAYMENT_MANUAL_REVIEW(PaymentStatus.MANUAL_REVIEW, null),
    PAYMENT_FRAUD_REVIEW(PaymentStatus.FRAUD_REVIEW, null),
    PAYMENT_REVIEW_APPROVED(PaymentStatus.VALIDATING, null),
    PAYMENT_REVIEW_REJECTED(PaymentStatus.REJECTED, null),
    REFUND_INITIATED(PaymentStatus.REFUND_PENDING, RefundStatus.INITIATED),
    REFUND_COMPLETED(PaymentStatus.REFUNDED, RefundStatus.COMPLETED),
    // The payment itself stays complete.
    REFUND_REJECTED(PaymentStatus.COMPLETED, RefundStatus.REJECTED),
    REFUND_FAILED(PaymentStatus.COMPLETED, RefundStatus.FAILED),
    REFUND_MANUAL_REVIEW(PaymentStatus.MANUAL_REVIEW, RefundStatus.MANUAL_REVIEW);

    private final PaymentStatus paymentStatus;

    private final RefundStatus refundStatus;

    PaymentEventType(PaymentStatus paymentStatus, RefundStatus refundStatus) {
        this.paymentStatus = paymentStatus;
        this.refundStatus = refundStatus;
    }

    static Optional<PaymentEventType> named(String name) {
        return Arrays.stream(values()).filter(type -> type.name().equals(name)).findFirst();
    }

    PaymentStatus paymentStatus() {
        return paymentStatus;
    }

    /** Null for events about the payment itself. */
    RefundStatus refundStatus() {
        return refundStatus;
    }
}
