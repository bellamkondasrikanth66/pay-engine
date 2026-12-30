package com.payengine.notification.notification;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record NotificationResponse(
        UUID id,
        @Schema(description = "The payment event that caused this notification") UUID eventId,
        UUID accountId,
        UUID paymentId,
        @Schema(description = "Only for notifications about a refund", nullable = true) UUID refundId,
        NotificationType type,
        Channel channel,
        String title,
        String message,
        NotificationStatus status,
        @Schema(description = "When the payment or refund changed") Instant occurredAt,
        Instant createdAt,
        @Schema(nullable = true) Instant readAt) {

    static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getEventId(),
                notification.getAccountId(),
                notification.getPaymentId(),
                notification.getRefundId(),
                notification.getType(),
                notification.getChannel(),
                notification.getTitle(),
                notification.getMessage(),
                notification.getStatus(),
                notification.getOccurredAt(),
                notification.getCreatedAt(),
                notification.getReadAt());
    }
}
