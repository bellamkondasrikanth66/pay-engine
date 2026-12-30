package com.payengine.fraud.event;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import com.payengine.fraud.support.PaymentEventStream;
import com.payengine.fraud.support.TestEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.fraud.support.FraudTestClient.body;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentOutcomeConsumptionIT {

    @Autowired
    private PaymentEventStream stream;

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private FraudDatabase database;

    @Autowired
    private MutableClock clock;

    @Autowired
    private MeterRegistry metrics;

    private final UUID source = UUID.randomUUID();

    private final UUID destination = UUID.randomUUID();

    @Test
    void addsTheOutcomeToTheAssessedAttempt() {
        TestEvent completed = event("PAYMENT_COMPLETED", null, clock.instant());
        assess(completed.paymentId());

        stream.publishAndAwait(completed);

        assertThat(database.outcome(completed.paymentId())).containsExactly("COMPLETED - false");
        assertThat(database.count("payment_activity", "source_account_id = ?", source)).isEqualTo(1);
        assertThat(database.count("payment_activity", "payment_id = ? AND assessed_at IS NOT NULL",
                completed.paymentId())).isEqualTo(1);
    }

    @Test
    void anOutcomeDoesNotCountAsAnotherAttempt() {
        for (int i = 0; i < 4; i++) {
            TestEvent completed = event("PAYMENT_COMPLETED", null, clock.instant());
            assess(completed.paymentId());
            stream.publishAndAwait(completed);
        }

        fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
        fraud.assess(source, destination, "10.00").assertDecision(50, "REVIEW", "EXCESSIVE_PAYMENT_VELOCITY");
    }

    @Test
    void threeFinancialRefusalsWithinTenMinutesHoldTheNextPayment() {
        refusals(2, "PAYMENT_REJECTED", "INSUFFICIENT_FUNDS");
        assess(UUID.randomUUID()).assertDecision(0, "ALLOW");

        refusals(1, "PAYMENT_REJECTED", "ACCOUNT_FROZEN");

        assess(UUID.randomUUID()).assertDecision(40, "REVIEW", "REPEATED_PAYMENT_FAILURES");
        fraud.assess(UUID.randomUUID(), destination, "10.00").assertDecision(0, "ALLOW");
        clock.advance(Duration.ofMinutes(10));
        assess(UUID.randomUUID()).assertDecision(0, "ALLOW");
    }

    @Test
    void outagesUnknownOutcomesAndBlockedPaymentsAreNotRefusals() {
        refusals(3, "PAYMENT_FAILED", "ACCOUNT_SERVICE_UNAVAILABLE");
        refusals(3, "PAYMENT_FAILED", "LEDGER_SERVICE_UNAVAILABLE");
        refusals(3, "PAYMENT_REJECTED", "PAYMENT_DECLINED");
        refusals(3, "PAYMENT_MANUAL_REVIEW", "LEDGER_OUTCOME_UNKNOWN");
        refusals(3, "REFUND_REJECTED", "INSUFFICIENT_FUNDS");

        assess(UUID.randomUUID()).assertDecision(0, "ALLOW");
    }

    @Test
    void repeatedDeliveryAndReplayCountOnce() {
        double duplicates = metrics.get("payengine.fraud.events.duplicates").counter().count();
        List<RecordMetadata> records = refusals(2, "PAYMENT_REJECTED", "INSUFFICIENT_FUNDS");
        TestEvent again = event("PAYMENT_REJECTED", "INSUFFICIENT_FUNDS", clock.instant());
        stream.publishAndAwait(again);
        clock.advance(Duration.ofMinutes(9));

        stream.publishAndAwait(again);
        stream.publishAndAwait(again);

        assertThat(metrics.get("payengine.fraud.events.duplicates").counter().count()).isEqualTo(duplicates + 2);
        assertThat(database.count("payment_activity", "source_account_id = ? AND qualifying_failure", source))
                .isEqualTo(records.size() + 1);
    }

    @Test
    void anEventThatWasStoredButNotConfirmedToKafkaIsHandledOnceAfterRestart() {
        TestEvent event = event("PAYMENT_REJECTED", "INSUFFICIENT_FUNDS", clock.instant());
        RecordMetadata record = stream.publishAndAwait(event);

        stream.restartConsumerFrom(record);
        stream.awaitHandled(record);

        assertThat(database.outcome(event.paymentId())).containsExactly("REJECTED INSUFFICIENT_FUNDS true");
        assertThat(database.isProcessed(event.id())).isTrue();
    }

    @Test
    void eventsPublishedWhileTheConsumerIsStoppedAreHandledLater() {
        stream.stopConsumer();
        TestEvent event = event("PAYMENT_COMPLETED", null, clock.instant());
        assess(event.paymentId()).assertDecision(0, "ALLOW");
        RecordMetadata record = stream.publish(event);
        assertThat(stream.isHandled(record)).isFalse();

        stream.startConsumer();
        stream.awaitHandled(record);

        assertThat(database.outcome(event.paymentId())).containsExactly("COMPLETED - false");
    }

    @Test
    void anOutcomeThatArrivesLateCountsForTheTimeItHappened() {
        for (int i = 0; i < 3; i++) {
            stream.publishAndAwait(event("PAYMENT_REJECTED", "INSUFFICIENT_FUNDS",
                    clock.instant().minus(Duration.ofMinutes(10))));
        }

        assess(UUID.randomUUID()).assertDecision(0, "ALLOW");
    }

    @Test
    void orderOfEventsAndAssessmentMakesNoDifference() {
        TestEvent rejected = event("PAYMENT_REJECTED", "INSUFFICIENT_FUNDS", clock.instant());
        rejected.set("aggregateSequence", 2);
        TestEvent initiated = TestEvent.of("PAYMENT_INITIATED").set("aggregateId", rejected.paymentId());

        stream.publishAndAwait(rejected);
        stream.publishAndAwait(initiated);
        assess(rejected.paymentId());

        assertThat(database.isProcessed(initiated.id())).isTrue();
        assertThat(database.outcome(rejected.paymentId())).containsExactly("REJECTED INSUFFICIENT_FUNDS true");
        assertThat(database.count("payment_activity", "source_account_id = ? AND assessed_at IS NOT NULL", source))
                .isEqualTo(1);
    }

    /** A payment from before fraud detection has no assessment, so it was no attempt. */
    @Test
    void outcomeWithoutAssessmentIsNoAttempt() {
        for (int i = 0; i < 6; i++) {
            stream.publishAndAwait(event("PAYMENT_COMPLETED", null, clock.instant()));
        }

        assertThat(database.count("payment_activity", "source_account_id = ?", source)).isEqualTo(6);
        assess(UUID.randomUUID()).assertDecision(0, "ALLOW");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_MANUAL_REVIEW",
            "REFUND_INITIATED", "REFUND_COMPLETED", "REFUND_REJECTED", "REFUND_FAILED", "REFUND_MANUAL_REVIEW"})
    void otherEventsAreRememberedAndChangeNothing(String type) {
        TestEvent event = TestEvent.of(type);

        RecordMetadata record = stream.publishAndAwait(event);

        assertThat(database.isProcessed(event.id())).isTrue();
        assertThat(database.count("payment_activity", "payment_id = ?", event.paymentId())).isZero();
        assertThat(stream.deadLettersOf(record)).isEmpty();
    }

    @Test
    void unknownEventTypeIsNoError() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("eventType", "PAYMENT_DISPUTED");

        assertThat(stream.deadLettersOf(stream.publishAndAwait(event))).isEmpty();
        assertThat(database.isProcessed(event.id())).isTrue();
    }

    @Test
    void readsWithItsOwnConsumerGroup() {
        assertThat(stream.group()).isEqualTo("fraud-service");
        assertThat(PaymentEventStream.DEAD_LETTER_TOPIC).isEqualTo(DeadLetters.TOPIC).endsWith(".fraud.dlt");
    }

    private List<RecordMetadata> refusals(int count, String type, String reason) {
        List<RecordMetadata> records = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            records.add(stream.publishAndAwait(event(type, reason, clock.instant())));
        }
        return records;
    }

    private TestEvent event(String type, String reason, Instant occurredAt) {
        TestEvent event = TestEvent.of(type)
                .set("occurredAt", occurredAt.toString())
                .setPayload("sourceAccountId", source.toString())
                .setPayload("destinationAccountId", destination.toString());
        return reason == null ? event : event.setPayload("reasonCode", reason);
    }

    private FraudTestClient.Response assess(UUID payment) {
        return fraud.assess(body(payment, source, destination, "10.00")).assertOk();
    }
}
