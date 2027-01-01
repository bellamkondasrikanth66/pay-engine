package com.payengine.observability;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.micrometer.tracing.CurrentTraceContext;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.slf4j.MDC;

/**
 * The spans that the framework does not know about. While tracing is off, all of this does nothing.
 *
 * <p>Work that somebody waits for is a child of the request. Work that happens later, for example after
 * an event or a restart, is a trace of its own with a link to its cause, because the cause did not wait
 * for it. Such a trace is recorded exactly if its cause was.
 */
public class Spans {

    /** The W3C format: version, trace ID, span ID and flags. */
    private static final Pattern TRACEPARENT =
            Pattern.compile("00-(?!0{32})([0-9a-f]{32})-(?!0{16})([0-9a-f]{16})-([0-9a-f]{2})");

    /** Any valid IDs will do, because nothing of it is ever exported. */
    private static final String UNRECORDED_TRACE = "00000000000000000000000000000001";

    private static final String UNRECORDED_SPAN = "0000000000000001";

    private final Tracer tracer;

    public Spans(Tracer tracer) {
        this.tracer = tracer;
    }

    /** For tests and for services without tracing. */
    public static Spans none() {
        return new Spans(Tracer.NOOP);
    }

    /** A step that the current work waits for. */
    public Scope child(String name) {
        return start(tracer.spanBuilder().name(name));
    }

    /** Work that nobody asked for, such as a regular check. */
    public Scope root(String name) {
        return start(tracer.spanBuilder().setNoParent().name(name));
    }

    /**
     * Work that happens after its cause.
     *
     * @param cause what {@link #current()} returned at that time, or null if it was not recorded
     */
    public Scope later(String name, String cause) {
        Matcher parts = cause == null ? null : TRACEPARENT.matcher(cause);
        if (parts == null || !parts.matches() || !isSampled(parts.group(3))) {
            return new Scope(Span.NOOP, tracer.currentTraceContext()
                    .newScope(context(UNRECORDED_TRACE, UNRECORDED_SPAN, false)));
        }
        return start(tracer.spanBuilder().setNoParent().name(name)
                .addLink(new Link(context(parts.group(1), parts.group(2), true))));
    }

    /** The current span in the W3C format, or null if it is not recorded. It is stored with work for later. */
    public String current() {
        TraceContext context = tracer.currentTraceContext().context();
        if (context == null || !Boolean.TRUE.equals(context.sampled())) {
            return null;
        }
        String traceparent = "00-" + context.traceId() + "-" + context.spanId() + "-01";
        return TRACEPARENT.matcher(traceparent).matches() ? traceparent : null;
    }

    private Scope start(Span.Builder builder) {
        String correlationId = MDC.get("correlationId");
        if (correlationId != null) {
            builder.tag("correlation.id", correlationId);
        }
        Span span = builder.start();
        return new Scope(span, tracer.currentTraceContext().newScope(span.context()));
    }

    private TraceContext context(String traceId, String spanId, boolean sampled) {
        return tracer.traceContextBuilder().traceId(traceId).spanId(spanId).sampled(sampled).build();
    }

    private static boolean isSampled(String flags) {
        return (Integer.parseInt(flags, 16) & 1) == 1;
    }

    /** Ends the span, and makes the previous one current again. */
    public static final class Scope implements AutoCloseable {

        private final Span span;

        private final CurrentTraceContext.Scope current;

        private Scope(Span span, CurrentTraceContext.Scope current) {
            this.span = span;
            this.current = current;
        }

        /** @param value one of a few words, never a name, an amount or a text that somebody entered */
        public Scope tag(String name, Object value) {
            span.tag(name, String.valueOf(value));
            return this;
        }

        /** Only its type is sent, because a message could contain anything. See {@link SafeSpanExporter}. */
        public void failed(Throwable error) {
            span.error(error);
        }

        @Override
        public void close() {
            current.close();
            span.end();
        }
    }
}
