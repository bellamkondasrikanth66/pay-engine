package com.payengine.notification.notification;

/**
 * What a customer is told. The texts name only the amount and the payment's reference. In
 * particular, they never say why another customer's account caused a problem.
 */
public enum NotificationType {
    PAYMENT_COMPLETED("Payment completed", "Your payment of %s was completed. Reference: %s."),
    PAYMENT_RECEIVED("Payment received", "You received a payment of %s. Reference: %s."),
    PAYMENT_REJECTED("Payment rejected", "Your payment of %s was rejected and no money was moved. Reference: %s."),
    PAYMENT_FAILED("Payment failed",
            "Your payment of %s could not be processed and no money was moved. Reference: %s."),
    PAYMENT_UNDER_REVIEW("Payment under review",
            "We are still confirming your payment of %s. Please do not send it again. Reference: %s."),
    /** Says neither which check stopped the payment nor what would have passed it. */
    PAYMENT_HELD_FOR_REVIEW("Payment held for review",
            "Your payment of %s is being reviewed before it is sent. No money was moved. Reference: %s."),
    /** Does not say that money moved, because an approved payment can still be refused. */
    PAYMENT_REVIEW_APPROVED("Payment review passed",
            "Your payment of %s passed its review and will now be processed. This does not confirm that it was "
                    + "completed. Reference: %s."),
    PAYMENT_REVIEW_REJECTED("Payment declined",
            "Your payment of %s was declined after a review and no money was moved. Reference: %s."),
    REFUND_RECEIVED("Refund received", "Your payment of %s was refunded to your account. Reference: %s."),
    REFUND_ISSUED("Refund issued", "A payment of %s that you received was refunded to the payer. Reference: %s."),
    REFUND_REJECTED("Refund rejected",
            "The refund of your payment of %s was rejected and no money was moved. Reference: %s."),
    REFUND_FAILED("Refund failed",
            "The refund of your payment of %s could not be processed and no money was moved. Reference: %s."),
    REFUND_UNDER_REVIEW("Refund under review",
            "We are still confirming the refund of your payment of %s. Reference: %s.");

    private final String title;

    private final String message;

    NotificationType(String title, String message) {
        this.title = title;
        this.message = message;
    }

    String title() {
        return title;
    }

    String message(String amount, String paymentReference) {
        return message.formatted(amount, paymentReference);
    }
}
