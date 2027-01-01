package com.payengine.fraud.event;

import java.time.Duration;
import java.time.Instant;

import com.payengine.fraud.correlation.CorrelationId;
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

    PaymentEventListener(PaymentEventReader reader, PaymentEventHandler handler, ConsumerMetrics metrics,
            Workspaces workspaces) {
        this.reader = reader;
        this.handler = handler;
        this.metrics = metrics;
        this.workspaces = workspaces;
    }

    /** Returning normally commits the offset, so nothing may be left to do afterwards. */
    @KafkaListener(id = "payment-events", idIsGroup = false, topics = TOPIC)
    void onEvent(ConsumerRecord<byte[], byte[]> record) {
        PaymentEvent event = reader.read(record.value());
        try (CorrelationId.Scope scope = CorrelationId.use(event.envelope().correlationId());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(event.envelope().workspaceId())) {
            if (isObsolete(event)) {
                metrics.obsolete().increment();
                return;
            }
            boolean duplicate = !handler.handle(event);
            if (duplicate) {
                metrics.duplicates().increment();
            }
            else {
                metrics.consumed(event.outcome()).increment();
                metrics.delay().record(Duration.between(event.envelope().occurredAt(), Instant.now()));
            }
            log.atInfo()
                    .addKeyValue("eventId", event.envelope().eventId())
                    .addKeyValue("paymentId", event.envelope().aggregateId())
                    .addKeyValue("eventType", event.envelope().eventType())
                    .addKeyValue("duplicate", duplicate)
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
