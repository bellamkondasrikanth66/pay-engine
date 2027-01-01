package com.payengine.reconciliation.event;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Function;
import java.util.function.Predicate;

import com.payengine.observability.EventTraces;
import com.payengine.observability.Spans;
import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.event.EventReader.Event;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Returning normally commits the offset, so nothing may be left to do afterwards. */
@Component
class EventListener {

    private static final Logger log = LoggerFactory.getLogger(EventListener.class);

    private final EventReader reader;

    private final EventHandler handler;

    private final ConsumerMetrics metrics;

    private final Workspaces workspaces;

    private final Spans spans;

    EventListener(EventReader reader, EventHandler handler, ConsumerMetrics metrics, Workspaces workspaces,
            Spans spans) {
        this.reader = reader;
        this.handler = handler;
        this.metrics = metrics;
        this.workspaces = workspaces;
        this.spans = spans;
    }

    @KafkaListener(id = "payment-events", groupId = "${payengine.consumer.payment-group}", idIsGroup = false,
            topics = Source.PAYMENT_TOPIC)
    void onPaymentEvent(ConsumerRecord<byte[], byte[]> record) {
        handle(Source.PAYMENT, record, reader::readPaymentEvent, handler::handlePaymentEvent);
    }

    @KafkaListener(id = "ledger-events", groupId = "${payengine.consumer.ledger-group}", idIsGroup = false,
            topics = Source.LEDGER_TOPIC)
    void onLedgerEvent(ConsumerRecord<byte[], byte[]> record) {
        handle(Source.LEDGER, record, reader::readLedgerEvent, handler::handleLedgerEvent);
    }

    private <T> void handle(Source source, ConsumerRecord<byte[], byte[]> record, Function<byte[], Event<T>> read,
            Predicate<Event<T>> handle) {
        Event<T> event = read.apply(record.value());
        try (CorrelationId.Scope scope = CorrelationId.use(event.envelope().correlationId());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(event.envelope().workspaceId());
                Spans.Scope span = spans.later("reconciliation.observe", EventTraces.causeOf(record))) {
            if (isObsolete(event.envelope())) {
                metrics.obsolete(source).increment();
                return;
            }
            boolean duplicate = !handle.test(event);
            if (duplicate) {
                metrics.duplicates(source).increment();
            }
            else {
                metrics.consumed(source).increment();
                metrics.delay(source).record(Duration.between(event.envelope().occurredAt(), Instant.now()));
            }
            span.tag("event.type", event.envelope().eventType()).tag("duplicate", duplicate);
            log.atInfo()
                    .addKeyValue("eventId", event.envelope().eventId())
                    .addKeyValue("aggregateId", event.envelope().aggregateId())
                    .addKeyValue("eventType", event.envelope().eventType())
                    .addKeyValue("duplicate", duplicate)
                    .log("Event handled");
        }
    }

    /** A retired workspace still finishes what has begun. Only a removed one has no use for its events. */
    private boolean isObsolete(EventEnvelope event) {
        return switch (workspaces.find(event.workspaceId())) {
            case ACTIVE, RETIRED -> false;
            case PURGED -> true;
            case UNKNOWN -> throw new InvalidEventException(FailureReason.UNKNOWN_WORKSPACE,
                    "The workspace of the event is not known");
        };
    }
}
