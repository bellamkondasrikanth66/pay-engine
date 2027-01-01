package com.payengine.observability;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** Keeps what a service would send to the collector of traces, after everything unsafe was removed. */
@TestComponent
public class RecordedSpans implements SpanExporter {

    private final List<SpanData> spans = new CopyOnWriteArrayList<>();

    private final ObjectProvider<SdkTracerProvider> provider;

    RecordedSpans(ObjectProvider<SdkTracerProvider> provider) {
        this.provider = provider;
    }

    /** Switches tracing on for a test class and records everything. */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Import(RecordedSpans.class)
    @TestPropertySource(properties = {"TRACING_ENABLED=true", "TRACING_SAMPLING_PROBABILITY=1",
            "management.tracing.export.otlp.enabled=false"})
    public @interface Enabled {
    }

    public List<SpanData> all() {
        provider.getObject().forceFlush().join(5, TimeUnit.SECONDS);
        return List.copyOf(spans);
    }

    public List<SpanData> named(String name) {
        return all().stream().filter(span -> span.getName().equals(name)).toList();
    }

    public List<SpanData> childrenOf(SpanData parent) {
        return all().stream().filter(span -> span.getParentSpanId().equals(parent.getSpanId())).toList();
    }

    public void clear() {
        all();
        spans.clear();
    }

    /** In the form in which it is stored with work for later. */
    public static String traceparent(SpanData span) {
        return "00-" + span.getTraceId() + "-" + span.getSpanId() + "-01";
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> finished) {
        spans.addAll(finished);
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        return CompletableResultCode.ofSuccess();
    }
}
