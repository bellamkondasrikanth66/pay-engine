package com.payengine.notification.notification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Something one customer should be told.
 *
 * @param refundId only if it is about a refund
 * @param occurredAt when it happened, which can be long before the notification is created
 */
public record NewNotification(
        UUID eventId,
        UUID accountId,
        NotificationType type,
        UUID paymentId,
        UUID refundId,
        String paymentReference,
        BigDecimal amount,
        String currency,
        Instant occurredAt,
        String correlationId) {
}
