package com.payengine.notification.event;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.notification.notification.NewNotification;
import com.payengine.notification.notification.NotificationService;
import com.payengine.notification.notification.NotificationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the notifications for an event at most once, however often Kafka delivers it. The
 * record of the event and its notifications are committed together or not at all.
 */
@Component
class PaymentEventHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventHandler.class);

    private final ProcessedEvents processedEvents;

    private final NotificationService notifications;

    PaymentEventHandler(ProcessedEvents processedEvents, NotificationService notifications) {
        this.processedEvents = processedEvents;
        this.notifications = notifications;
    }

    @Transactional
    public Result handle(PaymentEvent event) {
        if (!processedEvents.add(event.envelope())) {
            return new Result(true, List.of());
        }
        if (event.type() == null || isOutdated(event) || isAlreadyKnown(event)) {
            return new Result(false, List.of());
        }
        List<NotificationType> created = new ArrayList<>();
        event.type().forPayer().ifPresent(
                type -> create(type, event, event.details().sourceAccountId(), created));
        event.type().forRecipient().ifPresent(
                type -> create(type, event, event.details().destinationAccountId(), created));
        return new Result(false, created);
    }

    /**
     * Events of a payment normally arrive in order, but one that is replayed from the
     * dead-letter topic comes late. An outcome is a fact and is still reported then, with the
     * time at which it occurred. Saying that a payment is under review would be wrong once
     * something later is known about it.
     */
    private boolean isOutdated(PaymentEvent event) {
        boolean late = processedEvents.hasLaterThan(event.envelope());
        if (late) {
            log.atWarn().addKeyValue("eventId", event.envelope().eventId())
                    .log("Event arrived after a later event of the same payment");
        }
        return late && event.type().isProvisional();
    }

    /**
     * Two events that would tell the payer the same thing again: the rejection that follows an
     * operator's decision, and a payment that is held directly after it was held, because its
     * repeated screening ended in a review.
     */
    private boolean isAlreadyKnown(PaymentEvent event) {
        return switch (event.type()) {
            case PAYMENT_REJECTED -> "REVIEW_REJECTED".equals(event.details().reasonCode());
            case PAYMENT_FRAUD_REVIEW -> processedEvents.directlyFollows(event.envelope(),
                    PaymentEventType.PAYMENT_FRAUD_REVIEW.name());
            default -> false;
        };
    }

    private void create(NotificationType type, PaymentEvent event, UUID accountId, List<NotificationType> created) {
        PaymentEvent.Details payment = event.details();
        int stored = notifications.create(new NewNotification(
                event.envelope().eventId(),
                accountId,
                type,
                payment.paymentId(),
                payment.refundId(),
                payment.paymentReference(),
                payment.amountAsDecimal(),
                payment.currency(),
                event.envelope().occurredAt(),
                event.envelope().correlationId()));
        for (int i = 0; i < stored; i++) {
            created.add(type);
        }
    }

    /** @param created the type of every stored notification */
    record Result(boolean duplicate, List<NotificationType> created) {
    }
}
