package com.payengine.outbox;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

/** Counters belong to this instance. The gauges describe the database, so all instances agree. */
class OutboxMetrics {

    private final Counter published;

    private final Counter failures;

    private final Counter retries;

    private final Timer publication;

    OutboxMetrics(MeterRegistry registry) {
        this.published = Counter.builder("payengine.outbox.published")
                .description("Events acknowledged by Kafka").register(registry);
        this.failures = Counter.builder("payengine.outbox.failures")
                .description("Publication attempts that Kafka did not acknowledge").register(registry);
        this.retries = Counter.builder("payengine.outbox.retries")
                .description("Publication attempts after the first one").register(registry);
        this.publication = Timer.builder("payengine.outbox.publication")
                .description("How long Kafka took to acknowledge an event, or to fail").register(registry);
    }

    static void describeBacklog(SampledGauges gauges, OutboxStore store) {
        gauges.from(store::backlog)
                .gauge("payengine.outbox.pending", "Events waiting to be published", OutboxStore.Backlog::pending)
                .gauge("payengine.outbox.failed", "Events that need an operator", OutboxStore.Backlog::failed)
                .gauge("payengine.outbox.oldest.age", "Age of the oldest event that should be published", "seconds",
                        Tags.empty(), backlog -> backlog.oldestAge().toMillis() / 1000.0);
    }

    void published() {
        published.increment();
    }

    void failed() {
        failures.increment();
    }

    void retried() {
        retries.increment();
    }

    void took(Duration duration) {
        publication.record(duration.toNanos(), TimeUnit.NANOSECONDS);
    }
}
