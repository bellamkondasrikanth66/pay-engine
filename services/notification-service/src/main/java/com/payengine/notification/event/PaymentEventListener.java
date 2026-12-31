package com.payengine.notification.event;

import com.payengine.notification.correlation.CorrelationId;
import com.payengine.workspace.WorkspaceContext;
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

    PaymentEventListener(PaymentEventReader reader, PaymentEventHandler handler, ConsumerMetrics metrics) {
        this.reader = reader;
        this.handler = handler;
        this.metrics = metrics;
    }

    /** Returning normally commits the offset, so nothing may be left to do afterwards. */
    @KafkaListener(id = "payment-events", idIsGroup = false, topics = TOPIC)
    void onEvent(ConsumerRecord<byte[], byte[]> record) {
        PaymentEvent event = reader.read(record.value());
        try (CorrelationId.Scope scope = CorrelationId.use(event.envelope().correlationId());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
            PaymentEventHandler.Result result = handler.handle(event);
            if (result.duplicate()) {
                metrics.duplicates().increment();
            }
            else {
                metrics.consumed(event.type()).increment();
                result.created().forEach(type -> metrics.created(type).increment());
            }
            log.atInfo()
                    .addKeyValue("eventId", event.envelope().eventId())
                    .addKeyValue("paymentId", event.envelope().aggregateId())
                    .addKeyValue("known", event.type() != null)
                    .addKeyValue("duplicate", result.duplicate())
                    .addKeyValue("notifications", result.created().size())
                    .log("Payment event handled");
        }
    }
}
