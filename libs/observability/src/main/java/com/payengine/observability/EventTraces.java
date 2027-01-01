package com.payengine.observability;

import java.nio.charset.StandardCharsets;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;

/** Carries the cause of an event in the standard header, so that whoever handles it can link to it. */
public final class EventTraces {

    private static final String HEADER = "traceparent";

    private EventTraces() {
    }

    /** @param cause from {@link Spans#current()}, or null if it is not recorded */
    public static void write(ProducerRecord<?, ?> event, String cause) {
        if (cause != null) {
            event.headers().add(HEADER, cause.getBytes(StandardCharsets.US_ASCII));
        }
    }

    /** For {@link Spans#later}, which also checks the value. Null if there is none. */
    public static String causeOf(ConsumerRecord<?, ?> event) {
        Header header = event.headers().lastHeader(HEADER);
        return header == null || header.value() == null ? null
                : new String(header.value(), StandardCharsets.US_ASCII);
    }
}
