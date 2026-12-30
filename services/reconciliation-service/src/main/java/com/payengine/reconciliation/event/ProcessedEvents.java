package com.payengine.reconciliation.event;

import java.time.Clock;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Remembers which events were handled. Call it in the transaction that handles the event. */
@Repository
class ProcessedEvents {

    private final JdbcClient jdbc;

    private final Clock clock;

    ProcessedEvents(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * If another transaction is handling the same event, this waits for it to end.
     *
     * @return false if the event was already handled
     */
    boolean add(Source source, EventEnvelope event) {
        return jdbc.sql("""
                INSERT INTO processed_events (consumer_name, event_id, event_type, aggregate_id, aggregate_sequence,
                    processed_at)
                VALUES (:consumer, :eventId, :eventType, :aggregateId, :sequence, :now)
                ON CONFLICT ON CONSTRAINT pk_processed_events DO NOTHING
                """)
                // Names the purpose and not the Kafka group, so a new group handles nothing twice.
                .param("consumer", source.name().toLowerCase() + "-projection")
                .param("eventId", event.eventId())
                .param("eventType", event.eventType())
                .param("aggregateId", event.aggregateId())
                .param("sequence", event.aggregateSequence())
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }
}
