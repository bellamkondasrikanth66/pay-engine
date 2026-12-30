package com.payengine.reconciliation.event;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.stereotype.Component;

/**
 * Moves an event that cannot be handled to its topic's dead-letter topic, with its original bytes and
 * a description of the problem. The offset of the original is committed only after Kafka has
 * acknowledged the copy.
 */
@Component
class DeadLetters implements ConsumerRecordRecoverer {

    private static final Logger log = LoggerFactory.getLogger(DeadLetters.class);

    private static final long PAUSE_AFTER_FAILURE_MILLIS = 1_000;

    private final DeadLetterPublishingRecoverer publisher;

    private final EventReader reader;

    private final ConsumerMetrics metrics;

    private final Clock clock;

    DeadLetters(KafkaTemplate<byte[], byte[]> kafka, EventReader reader, ConsumerMetrics metrics,
            Clock clock) {
        this.reader = reader;
        this.metrics = metrics;
        this.clock = clock;
        this.publisher = new DeadLetterPublishingRecoverer(kafka, (record, failure) ->
                new TopicPartition(Source.ofTopic(record.topic()).deadLetterTopic(), 0));
        publisher.setFailIfSendResultIsError(true);
        publisher.setHeadersFunction(this::describe);
        // Replaced by the headers below. Spring's own ones include stack traces.
        publisher.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.values());
    }

    @Override
    public void accept(ConsumerRecord<?, ?> record, Exception failure) {
        FailureReason reason = FailureReason.of(failure);
        try {
            publisher.accept(record, failure);
        }
        catch (RuntimeException ex) {
            log.atError().setCause(ex)
                    .addKeyValue("partition", record.partition())
                    .addKeyValue("offset", record.offset())
                    .log("The dead-letter topic did not accept an event. It stays in its topic and is tried again");
            pause();
            // Makes the container deliver the record again instead of committing its offset.
            throw ex;
        }
        metrics.deadLettered(Source.ofTopic(record.topic()), reason).increment();
        log.atError()
                .addKeyValue("eventId", findEventId(record).orElse("unknown"))
                .addKeyValue("topic", record.topic())
                .addKeyValue("partition", record.partition())
                .addKeyValue("offset", record.offset())
                .addKeyValue("reason", reason)
                .log("Event moved to the dead-letter topic");
    }

    private Headers describe(ConsumerRecord<?, ?> record, Exception failure) {
        Headers headers = new RecordHeaders();
        add(headers, "original-topic", record.topic());
        add(headers, "original-partition", Integer.toString(record.partition()));
        add(headers, "original-offset", Long.toString(record.offset()));
        findEventId(record).ifPresent(id -> add(headers, "event-id", id));
        add(headers, "failure-reason", FailureReason.of(failure).name());
        add(headers, "failed-at", clock.instant().toString());
        return headers;
    }

    private Optional<String> findEventId(ConsumerRecord<?, ?> record) {
        return reader.findEventId((byte[]) record.value());
    }

    private static void add(Headers headers, String name, String value) {
        headers.add(name, value.getBytes(StandardCharsets.UTF_8));
    }

    /** An event that is not retried comes back immediately, and must not cause a busy loop. */
    private static void pause() {
        try {
            Thread.sleep(PAUSE_AFTER_FAILURE_MILLIS);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
