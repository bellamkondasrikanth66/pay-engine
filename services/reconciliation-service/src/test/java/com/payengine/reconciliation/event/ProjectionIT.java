package com.payengine.reconciliation.event;

import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.support.Concurrently;
import com.payengine.reconciliation.support.EventStream;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.TestEvent;
import com.payengine.reconciliation.verification.VerificationProperties;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** What events do to the local copies of payments and ledger transactions. */
@IntegrationTest
class ProjectionIT {

    @Autowired
    private EventStream stream;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private Projections projections;

    @Autowired
    private EventReader reader;

    @Autowired
    private EventHandler handler;

    @Autowired
    private VerificationProperties properties;

    @Test
    void paymentAndItsRefundsAreProjected() {
        TestEvent completed = TestEvent.of("PAYMENT_COMPLETED");
        TestEvent rejected = completed.then("REFUND_INITIATED").then("REFUND_REJECTED");
        TestEvent refunded = rejected.then("REFUND_COMPLETED").setPayload("refundId", UUID.randomUUID());

        stream.publishAndAwait(completed);
        stream.publishAndAwait(rejected);
        stream.publishAndAwait(refunded);

        PaymentSnapshot payment = payment(completed);
        assertThat(payment.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(payment.eventSequence()).isEqualTo(5);
        assertThat(payment.ledgerReferenceId()).isEqualTo(completed.uuid("ledgerReferenceId"));
        assertThat(payment.ledgerTransactionId()).isEqualTo(completed.uuid("ledgerTransactionId"));
        assertThat(payment.refunds()).extracting(refund -> refund.status().name())
                .containsExactlyInAnyOrder("REJECTED", "COMPLETED");
        assertThat(payment.refunds()).filteredOn(refund -> refund.status() == RefundStatus.COMPLETED)
                .singleElement().satisfies(refund -> assertThat(refund.ledgerReversalId())
                        .isEqualTo(refunded.uuid("ledgerTransactionId")));
    }

    @Test
    void ledgerTransactionIsProjectedWithItsEvent() {
        TestEvent posted = TestEvent.posting("TRANSFER_POSTED");

        stream.publishAndAwait(posted);

        LedgerSnapshot transaction = projections.findTransaction(posted.uuid("transactionId")).orElseThrow();
        assertThat(transaction).isEqualTo(reader.readLedgerEvent(posted.bytes()).content());
        assertThat(database.count("ledger_snapshots", "transaction_id = ? AND event_id = ?",
                transaction.id(), posted.id())).isOne();
    }

    /** An event alone is never proof of a discrepancy, whichever side arrives first. */
    @Test
    void eitherSideMayArriveFirstAndOnlyPlansAVerificationAfterTheGracePeriod() {
        TestEvent transfer = TestEvent.posting("TRANSFER_POSTED");
        TestEvent payment = TestEvent.of("PAYMENT_COMPLETED")
                .setPayload("ledgerReferenceId", transfer.uuid("referenceId"))
                .setPayload("ledgerTransactionId", transfer.uuid("transactionId"));

        stream.publishAndAwait(transfer);
        assertThat(dueAfterGracePeriod(transfer.uuid("transactionId"), transfer)).isOne();
        stream.publishAndAwait(payment);
        assertThat(dueAfterGracePeriod(payment.aggregateId(), payment)).isOne();

        assertThat(projections.findClaiming(List.of(transfer.uuid("referenceId")), List.of()))
                .extracting(PaymentSnapshot::id).containsExactly(payment.aggregateId());
        assertThat(projections.findRelated(List.of(), List.of(payment.uuid("ledgerTransactionId"))))
                .extracting(LedgerSnapshot::id).containsExactly(transfer.uuid("transactionId"));
    }

    @Test
    void duplicateChangesNothing() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        stream.publishAndAwait(event);
        database.asOwner().update("DELETE FROM verification_queue WHERE subject_id = ?", event.aggregateId());

        stream.publishAndAwait(event);

        assertThat(database.count("processed_events", "event_id = ?", event.id())).isOne();
        assertThat(database.count("verification_queue", "subject_id = ?", event.aggregateId())).isZero();
    }

    @Test
    void concurrentDeliveriesOfOneEventAreHandledOnce() throws Exception {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");

        List<Boolean> handled = Concurrently.run(4,
                task -> handler.handlePaymentEvent(reader.readPaymentEvent(event.bytes())));

        assertThat(handled).containsOnlyOnce(true);
    }

    @Test
    void olderEventDoesNotReplaceANewerState() {
        TestEvent initiated = TestEvent.of("PAYMENT_INITIATED");
        TestEvent completed = initiated.then("PAYMENT_COMPLETED");

        stream.publishAndAwait(completed);
        stream.publishAndAwait(initiated);

        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(database.isProcessed(initiated.id())).isTrue();
    }

    @Test
    void eventsDeliveredAgainAfterARestartAreHarmless() {
        TestEvent initiated = TestEvent.of("PAYMENT_INITIATED");
        TestEvent completed = initiated.then("PAYMENT_COMPLETED");
        RecordMetadata first = stream.publishAndAwait(initiated);
        RecordMetadata last = stream.publishAndAwait(completed);

        stream.restartConsumerFrom(first);
        stream.awaitHandled(last);

        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(database.count("processed_events", "aggregate_id = ?", initiated.aggregateId())).isEqualTo(2);
    }

    @Test
    void eventsPublishedWhileTheConsumerIsStoppedAreCaughtUp() {
        stream.stopConsumer(EventStream.LEDGER);
        TestEvent transfer = TestEvent.posting("TRANSFER_POSTED");
        RecordMetadata record = stream.publish(transfer);
        assertThat(projections.findTransaction(transfer.uuid("transactionId"))).isEmpty();

        stream.startConsumer(EventStream.LEDGER);
        stream.awaitHandled(record);

        assertThat(projections.findTransaction(transfer.uuid("transactionId"))).isPresent();
    }

    @Test
    void scanThatWasReadEarlierDoesNotReplaceANewerEvent() {
        TestEvent initiated = TestEvent.of("PAYMENT_INITIATED");
        PaymentSnapshot scanned = reader.readPaymentEvent(initiated.bytes()).content();

        stream.publishAndAwait(initiated.then("PAYMENT_COMPLETED"));
        projections.save(scanned);

        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(payment(initiated).ledgerTransactionId()).isNotNull();
    }

    /** Some changes have no event, so the service may know more at the same event number. */
    @Test
    void answerOfTheServiceWinsOverAnEventWithTheSameNumber() {
        TestEvent initiated = TestEvent.of("PAYMENT_INITIATED");
        PaymentSnapshot event = reader.readPaymentEvent(initiated.bytes()).content();
        PaymentSnapshot processing = withStatus(event, PaymentStatus.PROCESSING, 0);

        projections.saveFromEvent(event);
        projections.save(processing);
        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.PROCESSING);

        projections.saveFromEvent(event);
        projections.save(withStatus(event, PaymentStatus.VALIDATING, -1));
        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.PROCESSING);

        projections.save(withStatus(event, PaymentStatus.RETRY_SCHEDULED, 1));
        assertThat(payment(initiated).status()).isEqualTo(PaymentStatus.RETRY_SCHEDULED);
    }

    private static PaymentSnapshot withStatus(PaymentSnapshot payment, PaymentStatus status, int secondsLater) {
        return new PaymentSnapshot(payment.id(), payment.paymentReference(), payment.sourceAccountId(),
                payment.destinationAccountId(), payment.amount(), payment.currency(), status,
                payment.ledgerReferenceId(), null, payment.eventSequence(), payment.createdAt(),
                payment.updatedAt().plusSeconds(secondsLater), List.of());
    }

    private PaymentSnapshot payment(TestEvent event) {
        return projections.findPayment(event.aggregateId()).orElseThrow();
    }

    private int dueAfterGracePeriod(UUID subject, TestEvent event) {
        return database.count("verification_queue", "subject_id = ? AND due_at = ?::timestamptz", subject,
                event.occurredAt().plus(properties.gracePeriod()).toString());
    }
}
