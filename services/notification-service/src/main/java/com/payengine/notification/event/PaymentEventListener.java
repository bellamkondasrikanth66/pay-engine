package com.payengine.notification.event;

import java.time.Duration;
import java.time.Instant;

import com.payengine.notification.correlation.CorrelationId;
import com.payengine.observability.EventTraces;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class PaymentEventListener {

    static final String TOPIC = "payengine.payment.events.v1";

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final PaymentEventReader reader;

    private final PaymentEventHandler handler;

    private final ConsumerMetrics metrics;

    private final Workspaces workspaces;

    private final Spans spans;

    PaymentEventListener(PaymentEventReader reader, PaymentEventHandler handler, ConsumerMetrics metrics,
            Workspaces workspaces, Spans spans) {
        this.reader = reader;
        this.handler = handler;
        this.metrics = metrics;
        this.workspaces = workspaces;
        this.spans = spans;
    }

    /** Returning normally commits the offset, so nothing may be left to do afterwards. */
    @KafkaListener(id = "payment-events", idIsGroup = false, topics = TOPIC)
    void onEvent(ConsumerRecord<byte[], byte[]> record) {
        PaymentEvent event = reader.read(record.value());
        try (CorrelationId.Scope scope = CorrelationId.use(event.envelope().correlationId());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(event.envelope().workspaceId());
                Spans.Scope span = spans.later("notification.process", EventTraces.causeOf(record))) {
            if (isObsolete(event)) {
                metrics.obsolete().increment();
                return;
            }
            PaymentEventHandler.Result result = handler.handle(event);
            if (result.duplicate()) {
                metrics.duplicates().increment();
            }
            else {
                metrics.consumed(event.type()).increment();
                metrics.delay().record(Duration.between(event.envelope().occurredAt(), Instant.now()));
                result.created().forEach(type -> metrics.created(type).increment());
            }
            span.tag("event.type", event.envelope().eventType()).tag("duplicate", result.duplicate());
            log.atInfo()
                    .addKeyValue("eventId", event.envelope().eventId())
                    .addKeyValue("paymentId", event.envelope().aggregateId())
                    .addKeyValue("known", event.type() != null)
                    .addKeyValue("duplicate", result.duplicate())
                    .addKeyValue("notifications", result.created().size())
                    .log("Payment event handled");
        }
    }

    /** A retired workspace still finishes what has begun. Only a removed one has no use for its events. */
    private boolean isObsolete(PaymentEvent event) {
        return switch (workspaces.find(event.envelope().workspaceId())) {
            case ACTIVE, RETIRED -> false;
            case PURGED -> true;
            case UNKNOWN -> throw new InvalidEventException(FailureReason.UNKNOWN_WORKSPACE,
                    "The workspace of the event is not known");
        };
    }
}
