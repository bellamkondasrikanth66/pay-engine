package com.payengine.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Something that happened to an aggregate, as the owning service describes it.
 *
 * @param topic where the event is published
 * @param aggregateType what kind of thing the event is about, such as PAYMENT
 * @param aggregateId also the Kafka key, so that all events of one aggregate stay in order
 * @param occurredAt when the business change happened, not when it was published
 * @param payload written as JSON; must not contain personal data or credentials
 */
public record NewEvent(
        String topic,
        String aggregateType,
        UUID aggregateId,
        String eventType,
        int schemaVersion,
        String correlationId,
        Instant occurredAt,
        Object payload) {
}
