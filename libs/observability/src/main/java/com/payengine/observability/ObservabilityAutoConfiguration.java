package com.payengine.observability;

import java.time.Duration;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** The settings that belong to it are in {@code observability.yml}, which every service imports. */
@AutoConfiguration(afterName = "org.springframework.boot.micrometer.metrics.autoconfigure"
        + ".CompositeMeterRegistryAutoConfiguration")
public class ObservabilityAutoConfiguration {

    @Bean
    MeterRules meterRules() {
        return new MeterRules();
    }

    @Bean
    SampledGauges sampledGauges(MeterRegistry registry,
            @Value("${payengine.metrics.sampling-interval:15s}") Duration interval) {
        return new SampledGauges(registry, interval);
    }

    @Bean
    MetricsToken metricsToken(@Value("${payengine.metrics.token:}") String token) {
        return new MetricsToken(token);
    }

    @Bean
    Spans spans(ObjectProvider<Tracer> tracer) {
        return new Spans(tracer.getIfAvailable(() -> Tracer.NOOP));
    }
}
