package com.payengine.notification.event;

import com.payengine.notification.support.IntegrationTest;
import com.payengine.notification.support.PaymentEventStream;
import com.payengine.notification.support.TestEvent;
import com.payengine.observability.RecordedSpans;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** A notification is a consequence of a payment and not a part of it. */
@IntegrationTest
@RecordedSpans.Enabled
class NotificationTracesIT {

    private static final String CAUSE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Autowired
    private PaymentEventStream stream;

    @Autowired
    private RecordedSpans spans;

    @Test
    void linksToTheEventAndIsOnlyRecordedIfTheEventWas() {
        stream.publishAndAwait(TestEvent.of("PAYMENT_COMPLETED"));
        assertThat(spans.named("notification.process")).isEmpty();

        stream.awaitHandled(stream.publish(TestEvent.of("PAYMENT_COMPLETED"), CAUSE));

        assertThat(spans.named("notification.process")).singleElement().satisfies(span -> {
            assertThat(span.getTraceId()).isNotEqualTo(CAUSE.substring(3, 35));
            assertThat(span.getParentSpanContext().isValid()).isFalse();
            assertThat(span.getLinks()).singleElement().satisfies(link ->
                    assertThat(link.getSpanContext().getTraceId()).isEqualTo(CAUSE.substring(3, 35)));
        });
    }
}
