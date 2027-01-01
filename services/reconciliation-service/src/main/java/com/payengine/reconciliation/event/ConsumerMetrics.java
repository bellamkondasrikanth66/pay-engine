package com.payengine.reconciliation.event;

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
        for (Source source : Source.values()) {
            consumed(source);
            duplicates(source);
            obsolete(source);
            delay(source);
            for (FailureReason reason : FailureReason.values()) {
                deadLettered(source, reason);
            }
        }
    }

    Counter consumed(Source source) {
        return Counter.builder("payengine.reconciliation.events.consumed")
                .description("Events handled, without duplicates").tag("source", source.name()).register(registry);
    }

    /**
     * An event that had to wait, for example because this service was stopped, counts with its whole
     * delay. Duplicates do not count.
     */
    Timer delay(Source source) {
        return Timer.builder("payengine.events.delay")
                .description("From a change until the event about it was handled")
                .tag("source", source.name()).register(registry);
    }

    Counter duplicates(Source source) {
        return Counter.builder("payengine.reconciliation.events.duplicates")
                .description("Events that had already been handled").tag("source", source.name()).register(registry);
    }

    /** Not processed, because all records of their workspace are gone. */
    Counter obsolete(Source source) {
        return Counter.builder("payengine.reconciliation.events.obsolete")
                .description("Events for workspaces that were removed").tag("source", source.name()).register(registry);
    }

    Counter deadLettered(Source source, FailureReason reason) {
        return Counter.builder("payengine.reconciliation.events.dead.lettered")
                .description("Events moved to a dead-letter topic")
                .tag("source", source.name()).tag("reason", reason.name()).register(registry);
    }
}
