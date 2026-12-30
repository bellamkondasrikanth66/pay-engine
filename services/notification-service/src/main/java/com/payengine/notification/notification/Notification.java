package com.payengine.notification.notification;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A text for one customer in one channel. Only the read status ever changes. */
@Entity
@Table(name = "notifications")
class Notification {

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID eventId;

    @Column(nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, updatable = false)
    private UUID paymentId;

    @Column(updatable = false)
    private UUID refundId;

    @Enumerated(EnumType.STRING)
    @Column(name = "notification_type", nullable = false, updatable = false)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Channel channel;

    @Column(nullable = false, updatable = false)
    private String title;

    @Column(nullable = false, updatable = false)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private NotificationStatus status;

    @Column(nullable = false, updatable = false)
    private String correlationId;

    @Column(nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(updatable = false)
    private Instant readAt;

    protected Notification() {
    }

    Notification(NewNotification source, Channel channel, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.eventId = source.eventId();
        this.accountId = source.accountId();
        this.paymentId = source.paymentId();
        this.refundId = source.refundId();
        this.type = source.type();
        this.channel = channel;
        this.title = type.title();
        this.message = type.message(format(source.amount(), source.currency()), source.paymentReference());
        this.status = NotificationStatus.DELIVERED;
        this.correlationId = source.correlationId();
        this.occurredAt = source.occurredAt();
        this.createdAt = createdAt;
    }

    private static String format(BigDecimal amount, String currency) {
        return "USD".equals(currency)
                ? NumberFormat.getCurrencyInstance(Locale.US).format(amount)
                : amount.toPlainString() + " " + currency;
    }

    UUID getId() {
        return id;
    }

    UUID getEventId() {
        return eventId;
    }

    UUID getAccountId() {
        return accountId;
    }

    UUID getPaymentId() {
        return paymentId;
    }

    UUID getRefundId() {
        return refundId;
    }

    NotificationType getType() {
        return type;
    }

    Channel getChannel() {
        return channel;
    }

    String getTitle() {
        return title;
    }

    String getMessage() {
        return message;
    }

    NotificationStatus getStatus() {
        return status;
    }

    Instant getOccurredAt() {
        return occurredAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getReadAt() {
        return readAt;
    }
}
