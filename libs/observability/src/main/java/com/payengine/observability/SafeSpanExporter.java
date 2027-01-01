package com.payengine.observability;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

/**
 * Keeps addresses with IDs and search terms, and the messages and stack traces of errors, out of what
 * leaves the process. The pattern of the path and the type of the error are left.
 */
class SafeSpanExporter implements SpanExporter {

    private static final Set<String> ADDRESSES = Set.of("http.url", "http.uri", "client.name", "url.full", "url.path",
            "url.query", "spring.cloud.gateway.route.uri");

    private static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

    private static final AttributeKey<String> EXCEPTION_TYPE = AttributeKey.stringKey("exception.type");

    private final SpanExporter exporter;

    SafeSpanExporter(SpanExporter exporter) {
        this.exporter = exporter;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        return exporter.export(spans.stream().<SpanData>map(SafeSpan::new).toList());
    }

    @Override
    public CompletableResultCode flush() {
        return exporter.flush();
    }

    @Override
    public CompletableResultCode shutdown() {
        return exporter.shutdown();
    }

    private static final class SafeSpan extends DelegatingSpanData {

        private final Attributes attributes;

        private SafeSpan(SpanData span) {
            super(span);
            var safe = span.getAttributes().toBuilder().removeIf(key -> ADDRESSES.contains(key.getKey()));
            span.getEvents().stream().map(event -> event.getAttributes().get(EXCEPTION_TYPE))
                    .filter(type -> type != null).findFirst()
                    .ifPresent(type -> safe.put(ERROR_TYPE, type.substring(type.lastIndexOf('.') + 1)));
            this.attributes = safe.build();
        }

        @Override
        public Attributes getAttributes() {
            return attributes;
        }

        @Override
        public List<EventData> getEvents() {
            return List.of();
        }

        @Override
        public StatusData getStatus() {
            return StatusData.create(super.getStatus().getStatusCode(), "");
        }
    }
}
