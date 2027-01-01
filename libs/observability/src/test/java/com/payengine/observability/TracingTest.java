package com.payengine.observability;

import java.util.List;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class TracingTest {

    private static final String CAUSE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @TestConfiguration(proxyBeanMethods = false)
    static class Export {

        @Bean
        InMemorySpanExporter exporter() {
            return InMemorySpanExporter.create();
        }
    }

    @Nested
    @SpringBootTest(classes = TestApplication.class, properties = {"TRACING_ENABLED=true",
            "TRACING_SAMPLING_PROBABILITY=1", "management.tracing.export.otlp.enabled=false"})
    @Import(Export.class)
    class WhenEverythingIsRecorded {

        @Autowired
        private Spans spans;

        @Autowired
        private InMemorySpanExporter exporter;

        @Autowired
        private SdkTracerProvider provider;

        @Autowired
        private ObservationRegistry observations;

        @BeforeEach
        void clear() {
            exported();
            exporter.reset();
        }

        private List<SpanData> exported() {
            provider.forceFlush().join(5, java.util.concurrent.TimeUnit.SECONDS);
            return exporter.getFinishedSpanItems();
        }

        private SpanData exported(String name) {
            return exported().stream().filter(span -> span.getName().equals(name)).findFirst().orElseThrow();
        }

        @Test
        void aStepBelongsToTheWorkThatWaitsForIt() {
            MDC.put("correlationId", "correlation-1");
            try (Spans.Scope request = spans.root("payment.create")) {
                try (Spans.Scope step = spans.child("fraud.assess")) {
                    step.tag("outcome", "ALLOW");
                }
            }
            finally {
                MDC.clear();
            }
            SpanData request = exported("payment.create");
            SpanData step = exported("fraud.assess");
            assertThat(step.getParentSpanId()).isEqualTo(request.getSpanId());
            assertThat(step.getTraceId()).isEqualTo(request.getTraceId());
            assertThat(step.getAttributes().get(AttributeKey.stringKey("outcome"))).isEqualTo("ALLOW");
            assertThat(step.getAttributes().get(AttributeKey.stringKey("correlation.id"))).isEqualTo("correlation-1");
            assertThat(spans.current()).as("nothing is left behind").isNull();
            assertThat(MDC.get("traceId")).isNull();
        }

        @Test
        void laterWorkIsATraceOfItsOwnWithALinkToItsCause() {
            String cause;
            try (Spans.Scope request = spans.root("payment.create")) {
                cause = spans.current();
                assertThat(MDC.get("traceId")).as("for the log").isEqualTo(cause.substring(3, 35));
            }
            try (Spans.Scope other = spans.root("poll"); Spans.Scope later = spans.later("payment.recover", cause)) {
                assertThat(spans.current()).isNotEqualTo(cause);
            }
            SpanData later = exported("payment.recover");
            SpanData request = exported("payment.create");
            assertThat(later.getTraceId()).isNotEqualTo(request.getTraceId());
            assertThat(later.getParentSpanContext().isValid()).isFalse();
            assertThat(later.getLinks()).singleElement().satisfies(link -> {
                assertThat(link.getSpanContext().getTraceId()).isEqualTo(request.getTraceId());
                assertThat(link.getSpanContext().getSpanId()).isEqualTo(request.getSpanId());
            });
        }

        @Test
        void whatFollowsFromAnUnrecordedCauseIsNotRecordedEither() {
            for (String cause : new String[] {null, "", "garbage", CAUSE.substring(0, 53) + "00",
                    "00-00000000000000000000000000000000-00f067aa0ba902b7-01"}) {
                try (Spans.Scope later = spans.later("notification.process", cause)) {
                    later.tag("outcome", "x");
                    assertThat(spans.current()).isNull();
                    spans.child("step").close();
                    Observation.createNotStarted("call", observations).observe(() -> { });
                }
            }
            assertThat(exported()).isEmpty();
        }

        @Test
        void addressesAndMessagesAreNotRecorded() {
            Observation call = Observation.createNotStarted("http.client.requests", observations)
                    .lowCardinalityKeyValue("uri", "/api/v1/accounts/{id}")
                    .highCardinalityKeyValue("http.url", "http://host/api/v1/accounts/42?email=ada@example.com")
                    .start();
            call.error(new IllegalStateException("ada@example.com is unknown"));
            call.stop();
            try (Spans.Scope step = spans.root("ledger.post")) {
                step.failed(new IllegalArgumentException("balance of ada@example.com"));
            }
            assertThat(exported()).hasSize(2);
            assertThat(exported().toString()).doesNotContain("ada@", "/42", "balance of")
                    .contains("/api/v1/accounts/{id}", "IllegalStateException", "IllegalArgumentException");
        }
    }

    @Nested
    @SpringBootTest(classes = TestApplication.class, properties = {"TRACING_ENABLED=true",
            "TRACING_SAMPLING_PROBABILITY=0", "management.tracing.export.otlp.enabled=false"})
    @Import(Export.class)
    class WhenNothingIsChosen {

        @Autowired
        private Spans spans;

        @Autowired
        private InMemorySpanExporter exporter;

        @Autowired
        private SdkTracerProvider provider;

        @Test
        void onlyWhatFollowsFromARecordedCauseIsRecorded() {
            spans.root("payment.create").close();
            spans.later("outbox.publish", CAUSE).close();

            provider.forceFlush().join(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(exporter.getFinishedSpanItems()).extracting(SpanData::getName)
                    .containsExactly("outbox.publish");
        }
    }

    @Nested
    @SpringBootTest(classes = TestApplication.class)
    class ByDefault {

        @Autowired
        private Spans spans;

        @Autowired
        private Tracer tracer;

        @Test
        void tracingIsOffAndHarmless() {
            try (Spans.Scope request = spans.root("payment.create"); Spans.Scope step = spans.child("step");
                    Spans.Scope later = spans.later("later", CAUSE)) {
                step.tag("outcome", "x").failed(new IllegalStateException());
                assertThat(spans.current()).isNull();
            }
            assertThat(tracer.currentSpan()).isNull();
        }

        @Test
        void aServiceWithoutTracingCanUseItToo() {
            try (Spans.Scope later = Spans.none().later("later", CAUSE)) {
                assertThat(Spans.none().current()).isNull();
            }
        }
    }
}
