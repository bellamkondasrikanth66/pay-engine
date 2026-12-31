package com.payengine.reconciliation.event;

import java.util.function.Function;
import java.util.function.Predicate;

import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.event.EventReader.Event;
import com.payengine.workspace.WorkspaceContext;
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

    EventListener(EventReader reader, EventHandler handler, ConsumerMetrics metrics) {
        this.reader = reader;
        this.handler = handler;
        this.metrics = metrics;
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
                WorkspaceContext.Scope workspace = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
            boolean duplicate = !handle.test(event);
            (duplicate ? metrics.duplicates(source) : metrics.consumed(source)).increment();
            log.atInfo()
                    .addKeyValue("eventId", event.envelope().eventId())
                    .addKeyValue("aggregateId", event.envelope().aggregateId())
                    .addKeyValue("eventType", event.envelope().eventType())
                    .addKeyValue("duplicate", duplicate)
                    .log("Event handled");
        }
    }
}
