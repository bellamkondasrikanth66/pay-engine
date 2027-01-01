package com.payengine.observability;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class SampledGaugesTest {

    private record Backlog(int waiting, Duration age) {
    }

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private final SampledGauges gauges = new SampledGauges(registry, Duration.ofMillis(20));

    private final AtomicInteger queries = new AtomicInteger();

    private final AtomicReference<Backlog> backlog = new AtomicReference<>(new Backlog(3, null));

    @AfterEach
    void stop() {
        gauges.stop();
    }

    private void register() {
        gauges.from(() -> {
            queries.incrementAndGet();
            if (backlog.get() == null) {
                throw new IllegalStateException("The database is gone");
            }
            return backlog.get();
        }).gauge("waiting", "Waiting", Backlog::waiting)
                .gauge("age", "Age", "seconds", Tags.empty(), value -> value.age() == null ? null : value.age().toSeconds());
    }

    private double value(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void readingAValueNeverCausesAQuery() {
        register();
        gauges.sample();

        for (int i = 0; i < 10; i++) {
            assertThat(value("waiting")).isEqualTo(3);
        }
        assertThat(queries).hasValue(1);
    }

    @Test
    void whatIsNotKnownIsNotZero() {
        register();
        assertThat(value("waiting")).as("before the first sample").isNaN();

        gauges.sample();
        assertThat(value("age")).as("a missing part").isNaN();

        backlog.set(null);
        gauges.sample();
        assertThat(value("waiting")).as("an old value would look like a current one").isNaN();
        assertThat(registry.get("payengine.metrics.sampling.failures").counter().count()).isEqualTo(1);

        backlog.set(new Backlog(5, Duration.ofSeconds(7)));
        gauges.sample();
        assertThat(value("waiting")).isEqualTo(5);
        assertThat(value("age")).isEqualTo(7);
    }

    @Test
    void valuesAreAskedForRegularlyEvenAfterAFailure() {
        register();
        backlog.set(null);
        gauges.start();

        await().until(() -> registry.get("payengine.metrics.sampling.failures").counter().count() > 1);
        backlog.set(new Backlog(8, null));
        await().until(() -> value("waiting") == 8);

        gauges.stop();
        assertThat(gauges.isRunning()).isFalse();
    }
}
