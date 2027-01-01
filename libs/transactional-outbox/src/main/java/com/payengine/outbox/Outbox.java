package com.payengine.outbox;

import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.payengine.observability.Spans;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores events in the service's own database. An event is committed or rolled back together
 * with the change it describes, and Kafka is not involved.
 */
public class Outbox {

    private final JdbcClient jdbc;

    private final JsonMapper json;

    private final Clock clock;

    private final Spans spans;

    Outbox(JdbcClient jdbc, JsonMapper json, Clock clock, Spans spans) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.spans = spans;
    }

    /**
     * Must be called in the transaction of the change, after that change was written. Two
     * changes to one aggregate must exclude each other, for example through a row lock or a
     * version column. If they do not, a unique constraint makes the second one fail.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(NewEvent event) {
        return append(event, Duration.ZERO);
    }

    /**
     * Stores an event that is published later. Only events of the same aggregate wait for it.
     *
     * @param delay how long it is kept at least; the event says when it occurred in any case
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(NewEvent event, Duration delay) {
        UUID id = UUID.randomUUID();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, aggregate_sequence, event_type,
                    schema_version, topic, partition_key, payload, correlation_id, occurred_at, status,
                    attempt_count, next_attempt_at, created_at, trace_parent)
                SELECT :id, :aggregateType, :aggregateId, COALESCE(MAX(aggregate_sequence), 0) + 1, :eventType,
                    :schemaVersion, :topic, :partitionKey, CAST(:payload AS jsonb), :correlationId, :occurredAt,
                    'PENDING', 0, :due, :now, :cause
                FROM outbox_events
                WHERE aggregate_type = :aggregateType AND aggregate_id = :aggregateId
                """)
                .param("id", id)
                .param("aggregateType", event.aggregateType())
                .param("aggregateId", event.aggregateId())
                .param("eventType", event.eventType())
                .param("schemaVersion", event.schemaVersion())
                .param("topic", event.topic())
                .param("partitionKey", event.aggregateId().toString())
                .param("payload", json.writeValueAsString(event.payload()))
                .param("correlationId", event.correlationId())
                .param("occurredAt", event.occurredAt().atOffset(ZoneOffset.UTC))
                .param("now", now)
                .param("due", now.plus(delay))
                .param("cause", spans.current(), Types.VARCHAR)
                .update();
        return id;
    }
}
