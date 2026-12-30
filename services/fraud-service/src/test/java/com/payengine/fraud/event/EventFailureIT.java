package com.payengine.fraud.event;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.PaymentEventStream;
import com.payengine.fraud.support.TestEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

/** No event may get lost, and one bad event may not stop the others. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class EventFailureIT {

    @Autowired
    private PaymentEventStream stream;

    @Autowired
    private FraudDatabase database;

    @Autowired
    private ConsumerProperties properties;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private MutableClock clock;

    @AfterEach
    void repair() {
        database.stopFailing();
        database.reconnectService();
        stream.acceptDeadLetters();
    }

    @Test
    void malformedJsonIsDeadLetteredUnchangedAndLaterEventsContinue() {
        double before = deadLettered(FailureReason.MALFORMED_JSON);
        TestEvent valid = TestEvent.of("PAYMENT_COMPLETED");
        byte[] malformed = "{\"eventId\": \u00e9".getBytes(StandardCharsets.UTF_8);

        // The same key, so that the valid event waits behind the broken one.
        RecordMetadata record = stream.publish(valid.paymentId().toString(), malformed);
        stream.publishAndAwait(valid);

        ConsumerRecord<byte[], byte[]> deadLetter = onlyDeadLetterOf(record);
        assertThat(deadLetter.value()).isEqualTo(malformed);
        assertThat(new String(deadLetter.key(), StandardCharsets.UTF_8)).isEqualTo(valid.paymentId().toString());
        assertThat(PaymentEventStream.headers(deadLetter)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "original-topic", PaymentEventStream.TOPIC,
                "original-partition", Integer.toString(record.partition()),
                "original-offset", Long.toString(record.offset()),
                "failure-reason", "MALFORMED_JSON",
                "failed-at", clock.instant().toString()));
        assertThat(database.outcome(valid.paymentId())).containsExactly("COMPLETED - false");
        assertThat(deadLettered(FailureReason.MALFORMED_JSON)).isEqualTo(before + 1);
    }

    @Test
    void unsupportedVersionIsDeadLetteredWithItsEventId() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("schemaVersion", 2);

        RecordMetadata record = stream.publishAndAwait(event);

        assertThat(PaymentEventStream.headers(onlyDeadLetterOf(record)))
                .containsEntry("failure-reason", "UNSUPPORTED_SCHEMA_VERSION")
                .containsEntry("event-id", event.id().toString());
        assertThat(database.isProcessed(event.id())).isFalse();
    }

    @Test
    void missingEventIdIsDeadLettered() {
        RecordMetadata record = stream.publishAndAwait(TestEvent.of("PAYMENT_COMPLETED").without("eventId"));

        assertThat(PaymentEventStream.headers(onlyDeadLetterOf(record)))
                .containsEntry("failure-reason", "INVALID_EVENT")
                .doesNotContainKey("event-id");
        assertThat(stream.failedDeliveries(record)).isLessThanOrEqualTo(1);
    }

    @Test
    void recordWithoutValueIsDeadLettered() {
        RecordMetadata record = stream.publish(UUID.randomUUID().toString(), null);
        stream.awaitHandled(record);

        assertThat(onlyDeadLetterOf(record).value()).isNull();
    }

    @Test
    void unexpectedErrorIsRetriedAndThenDeadLettered() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        database.failOnInsert("payment_activity", "NEW.payment_id = '%s'".formatted(event.paymentId()));

        RecordMetadata record = stream.publishAndAwait(event);

        assertThat(stream.failedDeliveries(record)).isEqualTo(properties.maxAttempts());
        assertThat(PaymentEventStream.headers(onlyDeadLetterOf(record)))
                .containsEntry("failure-reason", "PROCESSING_FAILED")
                .containsEntry("event-id", event.id().toString());
        assertThat(database.isProcessed(event.id())).isFalse();
    }

    @Test
    void temporaryErrorIsRetriedUntilItSucceeds() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        database.failOnInsert("payment_activity", "NEW.payment_id = '%s'".formatted(event.paymentId()));

        RecordMetadata record = stream.publish(event);
        stream.awaitFailedDeliveries(record, 1);
        database.stopFailing();
        stream.awaitHandled(record);

        assertThat(stream.deadLettersOf(record)).isEmpty();
        assertThat(database.outcome(event.paymentId())).containsExactly("COMPLETED - false");
    }

    @Test
    void unavailableDatabaseIsWaitedForWithoutDeadLetteringValidEvents() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        database.disconnectService();

        RecordMetadata record = stream.publish(event);
        stream.awaitFailedDeliveries(record, properties.maxAttempts() + 3);
        assertThat(stream.isHandled(record)).isFalse();
        database.reconnectService();
        stream.awaitHandled(record);

        assertThat(stream.deadLettersOf(record)).isEmpty();
        assertThat(database.outcome(event.paymentId())).containsExactly("COMPLETED - false");
    }

    @Test
    void eventStaysInItsTopicWhileTheDeadLetterTopicRefusesIt(CapturedOutput output) {
        TestEvent invalid = TestEvent.of("PAYMENT_COMPLETED").without("occurredAt");
        double before = deadLettered(FailureReason.INVALID_EVENT);
        stream.refuseDeadLetters();

        RecordMetadata record = stream.publish(invalid);
        stream.awaitRefusedDeadLetters(record, 2);
        assertThat(stream.isHandled(record)).isFalse();
        assertThat(deadLettered(FailureReason.INVALID_EVENT)).isEqualTo(before);
        stream.acceptDeadLetters();
        stream.awaitHandled(record);

        assertThat(onlyDeadLetterOf(record).value()).isEqualTo(invalid.bytes());
        assertThat(output).contains("did not accept an event").doesNotContain(invalid.payer().toString());
        assertThat(deadLettered(FailureReason.INVALID_EVENT)).isEqualTo(before + 1);
    }

    @Test
    void deadLetterCanBeReplayedAfterTheCauseIsFixed() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        database.failOnInsert("payment_activity", "NEW.payment_id = '%s'".formatted(event.paymentId()));
        ConsumerRecord<byte[], byte[]> deadLetter = onlyDeadLetterOf(stream.publishAndAwait(event));
        database.stopFailing();

        // Repeating the replay by mistake must be harmless too.
        for (int i = 0; i < 2; i++) {
            stream.awaitHandled(stream.publish(
                    new String(deadLetter.key(), StandardCharsets.UTF_8), deadLetter.value()));
        }

        assertThat(database.outcome(event.paymentId())).containsExactly("COMPLETED - false");
    }

    private ConsumerRecord<byte[], byte[]> onlyDeadLetterOf(RecordMetadata record) {
        List<ConsumerRecord<byte[], byte[]>> deadLetters = stream.deadLettersOf(record);
        assertThat(deadLetters).hasSize(1);
        return deadLetters.getFirst();
    }

    private double deadLettered(FailureReason reason) {
        return metrics.get("payengine.fraud.events.dead.lettered").tag("reason", reason.name())
                .counter().count();
    }
}
