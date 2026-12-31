package com.payengine.outbox;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import tools.jackson.databind.JsonNode;

/**
 * What consumers receive. Fields may be added but not renamed, removed or given another
 * meaning without a new schema version.
 */
@JsonPropertyOrder({"eventId", "eventType", "schemaVersion", "workspaceId", "aggregateType", "aggregateId",
        "aggregateSequence", "correlationId", "occurredAt", "source", "payload"})
record EventEnvelope(
        UUID eventId,
        String eventType,
        int schemaVersion,
        UUID workspaceId,
        String aggregateType,
        UUID aggregateId,
        long aggregateSequence,
        String correlationId,
        Instant occurredAt,
        String source,
        JsonNode payload) {

    static EventEnvelope of(OutboxEvent event, String source, JsonNode payload) {
        return new EventEnvelope(event.id(), event.eventType(), event.schemaVersion(), event.workspaceId(),
                event.aggregateType(), event.aggregateId(), event.aggregateSequence(), event.correlationId(), event.occurredAt(), source,
                payload);
    }
}
