package com.payengine.notification.event;

import java.util.List;
import java.util.UUID;

import com.payengine.notification.support.Concurrently;
import com.payengine.notification.support.IntegrationTest;
import com.payengine.notification.support.NotificationDatabase;
import com.payengine.notification.support.NotificationTestClient;
import com.payengine.notification.support.PaymentEventStream;
import com.payengine.notification.support.TestEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The way of an event from Kafka to notifications. */
@IntegrationTest
class PaymentEventConsumptionIT {

    @Autowired
    private PaymentEventStream stream;

    @Autowired
    private NotificationDatabase database;

    @Autowired
    private NotificationTestClient api;

    @Autowired
    private PaymentEventHandler handler;

    @Autowired
    private PaymentEventReader reader;

    @Autowired
    private MeterRegistry metrics;

    @AfterEach
    void repair() {
        database.stopFailing();
    }

    @Test
    void completedPaymentNotifiesPayerAndRecipient() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").setPayload("amount", "1200.50")
                .setPayload("paymentReference", "PAY-TEST00000001");

        stream.publishAndAwait(event);

        assertThat(database.notificationsFor(event.id())).containsExactlyInAnyOrder(
                event.payer() + " PAYMENT_COMPLETED IN_APP", event.recipient() + " PAYMENT_RECEIVED IN_APP");
        assertThat(onlyNotificationOf(event.payer()).<String>get("$.content[0].message"))
                .isEqualTo("Your payment of $1,200.50 was completed. Reference: PAY-TEST00000001.");
        assertThat(onlyNotificationOf(event.recipient()).<String>get("$.content[0].message"))
                .isEqualTo("You received a payment of $1,200.50. Reference: PAY-TEST00000001.");
        assertThat(onlyNotificationOf(event.payer()).<String>get("$.content[0].occurredAt"))
                .isEqualTo(event.occurredAt().toString());
    }

    @Test
    void completedRefundNotifiesBothCustomers() {
        TestEvent event = TestEvent.of("REFUND_COMPLETED");

        stream.publishAndAwait(event);

        assertThat(database.notificationsFor(event.id())).containsExactlyInAnyOrder(
                event.payer() + " REFUND_RECEIVED IN_APP", event.recipient() + " REFUND_ISSUED IN_APP");
    }

    /** The recipient must not learn about a payment that never arrived. */
    @ParameterizedTest
    @CsvSource({
            "PAYMENT_REJECTED, PAYMENT_REJECTED",
            "PAYMENT_FAILED, PAYMENT_FAILED",
            "PAYMENT_MANUAL_REVIEW, PAYMENT_UNDER_REVIEW",
            "PAYMENT_FRAUD_REVIEW, PAYMENT_HELD_FOR_REVIEW",
            "PAYMENT_REVIEW_APPROVED, PAYMENT_REVIEW_APPROVED",
            "PAYMENT_REVIEW_REJECTED, PAYMENT_REVIEW_REJECTED",
            "REFUND_REJECTED, REFUND_REJECTED",
            "REFUND_FAILED, REFUND_FAILED",
            "REFUND_MANUAL_REVIEW, REFUND_UNDER_REVIEW"
    })
    void otherOutcomesNotifyOnlyThePayer(String eventType, String notificationType) {
        TestEvent event = TestEvent.of(eventType).setPayload("reasonCode", "INSUFFICIENT_FUNDS");

        stream.publishAndAwait(event);

        assertThat(database.notificationsFor(event.id()))
                .containsExactly(event.payer() + " " + notificationType + " IN_APP");
        assertThat(onlyNotificationOf(event.payer()).body()).doesNotContainIgnoringCase("funds");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "REFUND_INITIATED"})
    void stepsBeforeAnOutcomeCreateNoNotification(String eventType) {
        TestEvent event = TestEvent.of(eventType);

        stream.publishAndAwait(event);

        assertThat(database.isProcessed(event.id())).isTrue();
        assertThat(database.notificationsFor(event.id())).isEmpty();
    }

    @Test
    void unknownEventTypeIsRecordedAndIgnored() {
        double unknown = count("payengine.notifications.events.consumed", "type", "UNKNOWN");
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("eventType", "PAYMENT_DISPUTED");

        RecordMetadata record = stream.publishAndAwait(event);

        assertThat(database.isProcessed(event.id())).isTrue();
        assertThat(database.notificationsFor(event.id())).isEmpty();
        assertThat(stream.deadLettersOf(record)).isEmpty();
        assertThat(count("payengine.notifications.events.consumed", "type", "UNKNOWN")).isEqualTo(unknown + 1);
    }

    @Test
    void repeatedEventHasNoSecondEffect() {
        double consumed = count("payengine.notifications.events.consumed", "type", "PAYMENT_COMPLETED");
        double duplicates = metrics.get("payengine.notifications.events.duplicates").counter().count();
        double created = count("payengine.notifications.created", "type", "PAYMENT_RECEIVED");
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");

        stream.publishAndAwait(event);
        stream.publishAndAwait(event);
        stream.publishAndAwait(event);

        assertThat(database.notificationsFor(event.id())).hasSize(2);
        assertThat(count("payengine.notifications.events.consumed", "type", "PAYMENT_COMPLETED"))
                .isEqualTo(consumed + 1);
        assertThat(metrics.get("payengine.notifications.events.duplicates").counter().count())
                .isEqualTo(duplicates + 2);
        assertThat(count("payengine.notifications.created", "type", "PAYMENT_RECEIVED")).isEqualTo(created + 1);
    }

    @Test
    void simultaneousDeliveriesHaveOneEffect() throws Exception {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");

        List<PaymentEventHandler.Result> results = Concurrently.run(8, i -> handler.handle(reader.read(event.bytes())));

        assertThat(results).filteredOn(result -> !result.duplicate()).hasSize(1);
        assertThat(database.notificationsFor(event.id())).hasSize(2);
    }

    @Test
    void eventIsDeliveredAgainIfTheServiceStopsBeforeCommittingItsOffset() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        RecordMetadata record = stream.publishAndAwait(event);
        double duplicates = metrics.get("payengine.notifications.events.duplicates").counter().count();

        stream.restartConsumerFrom(record);

        stream.awaitHandled(record);
        assertThat(metrics.get("payengine.notifications.events.duplicates").counter().count())
                .isGreaterThan(duplicates);
        assertThat(database.notificationsFor(event.id())).hasSize(2);
    }

    @Test
    void eventsPublishedWhileTheConsumerIsStoppedAreHandledLater() {
        stream.stopConsumer();
        TestEvent payment = TestEvent.of("PAYMENT_COMPLETED");
        TestEvent refund = payment.then("REFUND_COMPLETED");
        stream.publish(payment);
        RecordMetadata last = stream.publish(refund);
        assertThat(database.isProcessed(payment.id())).isFalse();

        stream.startConsumer();

        stream.awaitHandled(last);
        assertThat(database.notificationsFor(payment.id())).hasSize(2);
        assertThat(database.notificationsFor(refund.id())).hasSize(2);
    }

    @Test
    void failureLeavesNeitherTheRecordNorPartOfTheNotifications() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        database.failOnNotification("NEW.account_id = '%s'".formatted(event.recipient()));

        assertThatThrownBy(() -> handler.handle(reader.read(event.bytes()))).hasMessageContaining("injected failure");

        assertThat(database.isProcessed(event.id())).isFalse();
        assertThat(database.notificationsFor(event.id())).isEmpty();

        database.stopFailing();
        handler.handle(reader.read(event.bytes()));
        assertThat(database.notificationsFor(event.id())).hasSize(2);
    }

    @Test
    void lateOutcomeIsStillReported() {
        TestEvent payment = TestEvent.of("PAYMENT_COMPLETED");
        TestEvent refund = payment.then("REFUND_COMPLETED");

        stream.publishAndAwait(refund);
        stream.publishAndAwait(payment);

        assertThat(database.notificationsFor(refund.id())).hasSize(2);
        assertThat(database.notificationsFor(payment.id())).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_MANUAL_REVIEW", "PAYMENT_FRAUD_REVIEW", "PAYMENT_REVIEW_APPROVED"})
    void lateReviewNoticeIsOutdated(String eventType) {
        TestEvent review = TestEvent.of(eventType);
        TestEvent outcome = review.then("PAYMENT_COMPLETED");

        stream.publishAndAwait(outcome);
        stream.publishAndAwait(review);

        assertThat(database.notificationsFor(outcome.id())).hasSize(2);
        assertThat(database.isProcessed(review.id())).isTrue();
        assertThat(database.notificationsFor(review.id())).isEmpty();
    }

    @Test
    void approvalIsNotReportedAsMovedMoney() {
        TestEvent approved = TestEvent.of("PAYMENT_REVIEW_APPROVED");

        stream.publishAndAwait(approved);

        assertThat(onlyNotificationOf(approved.payer()).<String>get("$.content[0].message"))
                .contains("will now be processed").contains("does not confirm that it was completed");
        assertThat(api.read("/api/v1/notifications/accounts/" + approved.recipient()).assertOk()
                .<Integer>get("$.totalElements")).isZero();
    }

    @Test
    void approvedPaymentIsFollowedByItsActualOutcome() {
        TestEvent held = TestEvent.of("PAYMENT_FRAUD_REVIEW");
        TestEvent approved = held.then("PAYMENT_REVIEW_APPROVED");
        TestEvent refused = approved.then("PAYMENT_REJECTED");

        stream.publish(held);
        stream.publish(approved);
        stream.publishAndAwait(refused);

        assertThat(database.notificationsFor(refused.id()))
                .containsExactly(held.payer() + " PAYMENT_REJECTED IN_APP");
        assertThat(api.read("/api/v1/notifications/accounts/" + held.payer()).<Integer>get("$.totalElements"))
                .isEqualTo(3);
    }

    @Test
    void operatorsRejectionIsReportedOnce() {
        TestEvent decision = TestEvent.of("PAYMENT_REVIEW_REJECTED");
        TestEvent rejection = decision.then("PAYMENT_REJECTED").setPayload("reasonCode", "REVIEW_REJECTED");

        stream.publish(decision);
        stream.publishAndAwait(rejection);

        assertThat(database.isProcessed(rejection.id())).isTrue();
        assertThat(onlyNotificationOf(decision.payer()).<String>get("$.content[0].type"))
                .isEqualTo("PAYMENT_REVIEW_REJECTED");
    }

    /** The first time the payment could not be screened, and the second time it needs a review. */
    @Test
    void paymentThatIsHeldAgainDirectlyIsReportedOnce() {
        TestEvent unscreened = TestEvent.of("PAYMENT_FRAUD_REVIEW")
                .setPayload("reasonCode", "FRAUD_SCREENING_UNAVAILABLE");
        TestEvent review = unscreened.then("PAYMENT_FRAUD_REVIEW");
        TestEvent approved = review.then("PAYMENT_REVIEW_APPROVED");
        TestEvent expired = approved.then("PAYMENT_FRAUD_REVIEW").setPayload("reasonCode", "REVIEW_APPROVAL_EXPIRED");

        for (TestEvent event : List.of(unscreened, review, approved, expired)) {
            stream.publishAndAwait(event);
        }

        assertThat(database.notificationsFor(unscreened.id())).hasSize(1);
        assertThat(database.notificationsFor(review.id())).isEmpty();
        // This is news: the payer had been told that the payment would be processed.
        assertThat(database.notificationsFor(expired.id())).hasSize(1);
    }

    private NotificationTestClient.Response onlyNotificationOf(UUID account) {
        NotificationTestClient.Response page = api.read("/api/v1/notifications/accounts/" + account).assertOk();
        assertThat(page.<Integer>get("$.totalElements")).isEqualTo(1);
        return page;
    }

    private double count(String counter, String tag, String value) {
        return metrics.get(counter).tag(tag, value).counter().count();
    }
}
