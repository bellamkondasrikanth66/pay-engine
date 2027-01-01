package com.payengine.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * A stored event that one publisher has claimed.
 *
 * @param leaseOwner unique to the claim
 * @param cause      the span that stored the event, or null if it was not recorded
 */
record OutboxEvent(
        UUID id,
        UUID workspaceId,
        String aggregateType,
        UUID aggregateId,
        long aggregateSequence,
        String eventType,
        int schemaVersion,
        String topic,
        String partitionKey,
        String payload,
        String correlationId,
        Instant occurredAt,
        int attemptCount,
        UUID leaseOwner,
        String cause) {
}
