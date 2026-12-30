package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.reconciliation.support.EventStream;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestEvent;
import com.payengine.reconciliation.support.TestPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole way from an event to a result, whichever service is heard first. */
@IntegrationTest
class EventVerificationIT {

    @Autowired
    private EventStream stream;

    @Autowired
    private VerificationWorker worker;

    @Autowired
    private VerificationProperties properties;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private TestPayment payment;

    @BeforeEach
    void reset() {
        sources.reset();
        database.clear();
        payment = TestPayment.completed("200.00", clock.instant());
    }

    @Test
    void paymentThatIsHeardBeforeItsTransferIsNoFinding() {
        stream.publishAndAwait(completed());
        worker.verifyDueSubjects();
        assertThat(outcome()).as("within the grace period").isNull();

        stream.publishAndAwait(transferred());
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertMatchedWithoutAsking();
    }

    @Test
    void transferThatIsHeardBeforeItsPaymentIsNoFinding() {
        stream.publishAndAwait(transferred());
        worker.verifyDueSubjects();
        assertThat(findings()).isEmpty();

        stream.publishAndAwait(completed());
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertMatchedWithoutAsking();
    }

    /** One topic can be far behind. Then only the services themselves know what happened. */
    @Test
    void missingEventIsNoFindingIfTheServicesAgree() {
        sources.put(payment.snapshot());
        sources.put(payment.transfer());

        stream.publishAndAwait(completed());
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertThat(findings()).isEmpty();
        assertThat(outcome()).isEqualTo("MATCHED");
    }

    @Test
    void differenceThatTheServicesConfirmBecomesAFindingAfterTheGracePeriod() {
        sources.put(payment.snapshot());

        stream.publishAndAwait(completed());
        worker.verifyDueSubjects();
        assertThat(findings()).isEmpty();
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertThat(findings()).containsExactly("MISSING_LEDGER_POSTING");
    }

    @Test
    void postingForAHeldPaymentIsFound() {
        TestPayment held = TestPayment.of("200.00", PaymentStatus.FRAUD_REVIEW, clock.instant());
        sources.put(held.snapshot());
        sources.put(held.transfer());
        TestEvent posted = TestEvent.posting("TRANSFER_POSTED").setPayload("referenceId", held.ledgerReference)
                .set("occurredAt", clock.instant().toString());

        stream.publishAndAwait(posted);
        // The ledger is asked for the transaction of the event, so it has to know that one.
        sources.put(held.posting(posted.uuid("transactionId"), "USD", "200.00", held.source, held.destination));
        clock.advance(properties.gracePeriod().plus(Duration.ofSeconds(1)));
        worker.verifyDueSubjects();

        assertThat(findings()).isNotEmpty().containsOnly("HELD_PAYMENT_WITH_POSTING");
    }

    /** Nothing else reports a deposit, so its event would otherwise be believed without proof. */
    @Test
    void depositIsAcceptedOnlyIfTheLedgerKnowsIt() {
        TestEvent known = deposited();
        TestEvent unknown = deposited();
        sources.put(new LedgerSnapshot(known.uuid("transactionId"), known.uuid("referenceId"),
                TransactionType.DEPOSIT, new BigDecimal("1000.00"), "USD", null, null, payment.source,
                clock.instant()));

        stream.publishAndAwait(known);
        stream.publishAndAwait(unknown);
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertThat(ledgerOutcome(known.uuid("transactionId"))).isEqualTo("EXPECTED");
        assertThat(ledgerOutcome(unknown.uuid("transactionId"))).isEqualTo("INCONCLUSIVE");
        assertThat(database.asOwner().queryForList("SELECT finding_type || ' ' || ledger_transaction_id || ' ' "
                + "|| amount FROM reconciliation_findings", String.class))
                .containsExactly("UNKNOWN_OR_INCONCLUSIVE " + unknown.uuid("transactionId") + " 1000.00");
    }

    private void assertMatchedWithoutAsking() {
        assertThat(findings()).isEmpty();
        assertThat(outcome()).isEqualTo("MATCHED");
        assertThat(ledgerOutcome(payment.snapshot().ledgerTransactionId())).isEqualTo("MATCHED");
        assertThat(sources.requests("/")).isEmpty();
    }

    private TestEvent completed() {
        return TestEvent.of("PAYMENT_COMPLETED")
                .set("aggregateId", payment.id).setPayload("paymentId", payment.id)
                .set("occurredAt", clock.instant().toString())
                .setPayload("paymentReference", payment.reference())
                .setPayload("sourceAccountId", payment.source)
                .setPayload("destinationAccountId", payment.destination)
                .setPayload("ledgerReferenceId", payment.ledgerReference)
                .setPayload("ledgerTransactionId", payment.snapshot().ledgerTransactionId());
    }

    private TestEvent deposited() {
        return TestEvent.posting("DEPOSIT_POSTED").set("occurredAt", clock.instant().toString())
                .setPayload("amount", "1000.00");
    }

    private TestEvent transferred() {
        UUID transaction = payment.snapshot().ledgerTransactionId();
        return TestEvent.posting("TRANSFER_POSTED").set("aggregateId", transaction)
                .set("occurredAt", clock.instant().toString())
                .setPayload("transactionId", transaction)
                .setPayload("referenceId", payment.ledgerReference)
                .setPayload("entries", List.of(
                        Map.of("accountId", payment.source, "entryType", "DEBIT", "amount", "200.00"),
                        Map.of("accountId", payment.destination, "entryType", "CREDIT", "amount",
                                "200.00")));
    }

    private String ledgerOutcome(UUID transaction) {
        return database.asOwner().queryForObject("SELECT outcome FROM ledger_snapshots WHERE transaction_id = ?",
                String.class, transaction);
    }

    private String outcome() {
        return database.asOwner().queryForObject("SELECT outcome FROM payment_snapshots WHERE payment_id = ?",
                String.class, payment.id);
    }

    private List<String> findings() {
        return database.asOwner().queryForList("SELECT finding_type FROM reconciliation_findings", String.class);
    }
}
