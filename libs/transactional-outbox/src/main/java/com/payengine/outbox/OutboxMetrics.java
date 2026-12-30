package com.payengine.outbox;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;

import java.util.concurrent.TimeUnit;

/** Counters belong to this instance. The gauges read the database, so all instances agree. */
class OutboxMetrics {

    private final Counter published;

    private final Counter failures;

    private final Counter retries;

    OutboxMetrics(MeterRegistry registry, OutboxStore store) {
        this.published = Counter.builder("payengine.outbox.published")
                .description("Events acknowledged by Kafka").register(registry);
        this.failures = Counter.builder("payengine.outbox.failures")
                .description("Publication attempts that Kafka did not acknowledge").register(registry);
        this.retries = Counter.builder("payengine.outbox.retries")
                .description("Publication attempts after the first one").register(registry);
        Gauge.builder("payengine.outbox.pending", store, s -> s.count("PENDING"))
                .description("Events waiting to be published").register(registry);
        Gauge.builder("payengine.outbox.failed", store, s -> s.count("FAILED"))
                .description("Events that need an operator").register(registry);
        TimeGauge.builder("payengine.outbox.oldest.age", store, TimeUnit.MILLISECONDS,
                        s -> s.ageOfOldestUnpublished().toMillis())
                .description("Age of the oldest event that is not published").register(registry);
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
}
