package com.payengine.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.boot.test.context.TestComponent;

/**
 * Reads metrics in the tests of all services. Counters only grow, and tests share them, so a test
 * compares two readings.
 */
@TestComponent
public class Measurements {

    private final MeterRegistry registry;

    private final SampledGauges gauges;

    Measurements(MeterRegistry registry, SampledGauges gauges) {
        this.registry = registry;
        this.gauges = gauges;
    }

    /** @return zero if nothing was counted yet */
    public long count(String counter, String... tags) {
        Counter found = registry.find(counter).tags(tags).counter();
        return found == null ? 0 : Math.round(found.count());
    }

    public long timed(String timer, String... tags) {
        return registry.find(timer).tags(tags).timers().stream().mapToLong(Timer::count).sum();
    }

    /** Asks the database first, which otherwise happens every few seconds. */
    public double gauge(String gauge, String... tags) {
        gauges.sample();
        Gauge found = registry.get(gauge).tags(tags).gauge();
        return found.value();
    }
}
