package com.payengine.observability;

import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.SpanExporters;
import org.springframework.context.annotation.Bean;

/** Replaces what the framework would add: which traces are recorded, and what is sent of them. */
@AutoConfiguration(beforeName = "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure"
        + ".OpenTelemetryTracingAutoConfiguration")
public class TracingAutoConfiguration {

    @Bean
    Sampler sampler(@Value("${management.tracing.sampling.probability:0.1}") double probability) {
        return Sampler.parentBased(new SampleLinkedTraces(probability));
    }

    @Bean
    SpanExporters safeSpanExporters(ObjectProvider<SpanExporter> exporters) {
        return SpanExporters.of(exporters.orderedStream().<SpanExporter>map(SafeSpanExporter::new).toList());
    }
}
