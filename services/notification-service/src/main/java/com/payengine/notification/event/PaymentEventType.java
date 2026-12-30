package com.payengine.notification.event;

import java.util.Arrays;
import java.util.Optional;

import com.payengine.notification.notification.NotificationType;

/**
 * The payment events this service knows, and what they tell the two customers. Steps on the
 * way to an outcome tell them nothing.
 */
enum PaymentEventType {
    PAYMENT_INITIATED(null, null),
    PAYMENT_COMPLETED(NotificationType.PAYMENT_COMPLETED, NotificationType.PAYMENT_RECEIVED),
    PAYMENT_REJECTED(NotificationType.PAYMENT_REJECTED, null),
    PAYMENT_FAILED(NotificationType.PAYMENT_FAILED, null),
    PAYMENT_PENDING_CONFIRMATION(null, null),
    PAYMENT_MANUAL_REVIEW(NotificationType.PAYMENT_UNDER_REVIEW, null),
    PAYMENT_FRAUD_REVIEW(NotificationType.PAYMENT_HELD_FOR_REVIEW, null),
    PAYMENT_REVIEW_APPROVED(NotificationType.PAYMENT_REVIEW_APPROVED, null),
    PAYMENT_REVIEW_REJECTED(NotificationType.PAYMENT_REVIEW_REJECTED, null),
    REFUND_INITIATED(null, null),
    REFUND_COMPLETED(NotificationType.REFUND_RECEIVED, NotificationType.REFUND_ISSUED),
    REFUND_REJECTED(NotificationType.REFUND_REJECTED, null),
    REFUND_FAILED(NotificationType.REFUND_FAILED, null),
    REFUND_MANUAL_REVIEW(NotificationType.REFUND_UNDER_REVIEW, null);

    private final NotificationType forPayer;

    private final NotificationType forRecipient;

    PaymentEventType(NotificationType forPayer, NotificationType forRecipient) {
        this.forPayer = forPayer;
        this.forRecipient = forRecipient;
    }

    static Optional<PaymentEventType> named(String name) {
        return Arrays.stream(values()).filter(type -> type.name().equals(name)).findFirst();
    }

    Optional<NotificationType> forPayer() {
        return Optional.ofNullable(forPayer);
    }

    Optional<NotificationType> forRecipient() {
        return Optional.ofNullable(forRecipient);
    }

    boolean isAboutRefund() {
        return name().startsWith("REFUND_");
    }

    /** Whether the event describes an open question that a later event of the payment answers. */
    boolean isProvisional() {
        return this == PAYMENT_MANUAL_REVIEW || this == PAYMENT_FRAUD_REVIEW || this == PAYMENT_REVIEW_APPROVED
                || this == REFUND_MANUAL_REVIEW;
    }
}
