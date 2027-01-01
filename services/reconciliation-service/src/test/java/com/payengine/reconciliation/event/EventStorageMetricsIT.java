package com.payengine.reconciliation.event;

import java.time.Duration;

import com.payengine.observability.SampledGauges;
import com.payengine.reconciliation.support.EventStream;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.TestEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Kafka itself has to tell the size, so this needs a real one. */
@IntegrationTest
class EventStorageMetricsIT {

    @Autowired
    private EventStream stream;

    @Autowired
    private SampledGauges gauges;

    @Autowired
    private MeterRegistry metrics;

    @Test
    void growsWithTheEvents() {
        stream.publishAndAwait(TestEvent.of("PAYMENT_COMPLETED"));
        double before = storedBytes();
        assertThat(before).isPositive();

        stream.publishAndAwait(TestEvent.of("PAYMENT_COMPLETED"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(storedBytes()).isGreaterThan(before));
    }

    private double storedBytes() {
        gauges.sample();
        return metrics.get("payengine.events.storage").gauge().value();
    }
}
