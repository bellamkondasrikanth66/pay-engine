package com.payengine.observability;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.SmartLifecycle;

/**
 * Gauges whose values have to be asked for, for example from the database. That happens in the
 * background and at a fixed interval, so reading the metrics never causes a query. While a value is
 * not known, its gauge is NaN and not zero.
 */
public class SampledGauges implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SampledGauges.class);

    private final MeterRegistry registry;

    private final Duration interval;

    private final Counter failures;

    private final List<Source<?>> sources = new CopyOnWriteArrayList<>();

    private ScheduledExecutorService sampler;

    SampledGauges(MeterRegistry registry, Duration interval) {
        this.registry = registry;
        this.interval = interval;
        this.failures = Counter.builder("payengine.metrics.sampling.failures")
                .description("Values that could not be asked for").register(registry);
    }

    /** @param reader one cheap query for all gauges that are added to the result */
    public <T> Source<T> from(Supplier<T> reader) {
        Source<T> source = new Source<>(reader);
        sources.add(source);
        return source;
    }

    /** Asks for all values now. */
    public void sample() {
        sources.forEach(Source::sample);
    }

    @Override
    public synchronized void start() {
        if (sampler == null && !sources.isEmpty()) {
            sampler = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("metrics-sampler").daemon().factory());
            sampler.scheduleWithFixedDelay(this::sample, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void stop() {
        if (sampler != null) {
            sampler.shutdownNow();
            sampler = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return sampler != null;
    }

    public final class Source<T> {

        private final Supplier<T> reader;

        /** Null while it is not known. */
        private volatile T value;

        private boolean failing;

        private Source(Supplier<T> reader) {
            this.reader = reader;
        }

        /** @param unit null if the value is a number of things */
        public Source<T> gauge(String name, String description, String unit, Tags tags,
                Function<T, Number> property) {
            Gauge.builder(name, this, source -> source.read(property)).description(description).baseUnit(unit)
                    .tags(tags).strongReference(true).register(registry);
            return this;
        }

        public Source<T> gauge(String name, String description, Function<T, Number> property) {
            return gauge(name, description, null, Tags.empty(), property);
        }

        private double read(Function<T, Number> property) {
            T current = value;
            Number number = current == null ? null : property.apply(current);
            return number == null ? Double.NaN : number.doubleValue();
        }

        private synchronized void sample() {
            try {
                value = reader.get();
                failing = false;
            }
            catch (RuntimeException ex) {
                value = null;
                failures.increment();
                if (!failing) {
                    log.atWarn().addKeyValue("reason", ex.getClass().getSimpleName())
                            .log("Values for metrics are not available");
                }
                failing = true;
            }
        }
    }
}
