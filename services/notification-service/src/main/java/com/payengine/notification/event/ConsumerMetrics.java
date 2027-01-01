package com.payengine.notification.event;

import com.payengine.notification.notification.NotificationType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.stereotype.Component;

/** Counts since the start of this instance. Labels have few values and never contain IDs. */
@Component
class ConsumerMetrics {

    private final MeterRegistry registry;

    ConsumerMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Registered at once, so that all of them are visible before the first event.
        for (PaymentEventType type : PaymentEventType.values()) {
            consumed(type);
        }
        consumed(null);
        duplicates();
        obsolete();
        delay();
        for (NotificationType type : NotificationType.values()) {
            created(type);
        }
        for (FailureReason reason : FailureReason.values()) {
            deadLettered(reason);
        }
    }

    /** @param type null for a type that this service does not know */
    Counter consumed(PaymentEventType type) {
        return Counter.builder("payengine.notifications.events.consumed")
                .description("Payment events handled, without duplicates")
                .tag("type", type == null ? "UNKNOWN" : type.name()).register(registry);
    }

    /**
     * An event that had to wait, for example because this service was stopped, counts with its whole
     * delay. Duplicates do not count.
     */
    Timer delay() {
        return Timer.builder("payengine.events.delay")
                .description("From a change until the event about it was handled").register(registry);
    }

    Counter duplicates() {
        return Counter.builder("payengine.notifications.events.duplicates")
                .description("Payment events that had already been handled").register(registry);
    }

    /** Not processed, because all records of their workspace are gone. */
    Counter obsolete() {
        return Counter.builder("payengine.notifications.events.obsolete")
                .description("Events for workspaces that were removed").register(registry);
    }

    Counter created(NotificationType type) {
        return Counter.builder("payengine.notifications.created")
                .description("Stored notifications").tag("type", type.name()).register(registry);
    }

    Counter deadLettered(FailureReason reason) {
        return Counter.builder("payengine.notifications.events.dead.lettered")
                .description("Payment events moved to the dead-letter topic")
                .tag("reason", reason.name()).register(registry);
    }
}
