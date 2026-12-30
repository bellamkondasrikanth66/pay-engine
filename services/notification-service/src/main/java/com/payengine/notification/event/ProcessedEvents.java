package com.payengine.notification.event;

import java.time.Clock;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Remembers which events were handled. Call it in the transaction that handles the event. */
@Repository
class ProcessedEvents {

    /** Names the purpose and not the Kafka group, so a new group does not repeat notifications. */
    private static final String CONSUMER = "payment-notifications";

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
    boolean add(PaymentEvent.Envelope event) {
        return jdbc.sql("""
                INSERT INTO processed_events (consumer_name, event_id, event_type, aggregate_id, aggregate_sequence,
                    processed_at)
                VALUES (:consumer, :eventId, :eventType, :aggregateId, :sequence, :now)
                ON CONFLICT ON CONSTRAINT pk_processed_events DO NOTHING
                """)
                .param("consumer", CONSUMER)
                .param("eventId", event.eventId())
                .param("eventType", event.eventType())
                .param("aggregateId", event.aggregateId())
                .param("sequence", event.aggregateSequence())
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update() == 1;
    }

    /** Whether the previous event of the same payment had this type. */
    boolean directlyFollows(PaymentEvent.Envelope event, String eventType) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM processed_events
                    WHERE consumer_name = :consumer AND aggregate_id = :aggregateId
                      AND aggregate_sequence = :sequence - 1 AND event_type = :eventType)
                """)
                .param("consumer", CONSUMER)
                .param("aggregateId", event.aggregateId())
                .param("sequence", event.aggregateSequence())
                .param("eventType", eventType)
                .query(Boolean.class)
                .single();
    }

    boolean hasLaterThan(PaymentEvent.Envelope event) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT FROM processed_events
                    WHERE consumer_name = :consumer AND aggregate_id = :aggregateId
                      AND aggregate_sequence > :sequence)
                """)
                .param("consumer", CONSUMER)
                .param("aggregateId", event.aggregateId())
                .param("sequence", event.aggregateSequence())
                .query(Boolean.class)
                .single();
    }
}
