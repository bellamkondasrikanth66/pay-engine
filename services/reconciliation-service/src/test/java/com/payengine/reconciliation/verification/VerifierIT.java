package com.payengine.reconciliation.verification;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.VerificationQueue;
import com.payengine.reconciliation.source.SourceService;
import com.payengine.reconciliation.source.SourceUnavailableException;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/** How evidence turns into findings, and what does not count as evidence. */
@IntegrationTest
class VerifierIT {

    @Autowired
    private Verifier verifier;

    @Autowired
    private VerificationWorker worker;

    @Autowired
    private VerificationQueue queue;

    @Autowired
    private Projections projections;

    @Autowired
    private VerificationProperties properties;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private Instant longAgo;

    @BeforeEach
    void reset() {
        sources.reset();
        database.asOwner().update("DELETE FROM verification_queue");
        database.asOwner().update("DELETE FROM reconciliation_findings WHERE subject_type = 'LEDGER'");
        longAgo = clock.instant().minus(Duration.ofDays(1));
    }

    @Test
    void confirmedDifferenceBecomesAFindingWithItsEvidence() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));

        Judgement judgement = verifier.verify(Subject.payment(payment.id));

        assertThat(judgement.outcome()).isEqualTo(Outcome.DISCREPANCY);
        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
        assertThat(database.asOwner().queryForObject("SELECT evidence FROM reconciliation_findings "
                + "WHERE subject_id = ?", String.class, payment.id)).startsWith("Payment " + payment.id)
                .contains("COMPLETED at event 2").endsWith("no ledger transactions");
        assertThat(outcome(payment)).isEqualTo("DISCREPANCY");
    }

    @Test
    void repeatedVerificationKeepsOneFindingAndItsFirstDetection() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        verifier.verify(Subject.payment(payment.id));
        Instant first = clock.instant();

        clock.advance(Duration.ofHours(1));
        verifier.verify(Subject.payment(payment.id));
        verifier.check(Subject.payment(payment.id));

        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
        assertThat(database.count("reconciliation_findings", "subject_id = ? AND first_detected_at <= "
                + "?::timestamptz AND last_verified_at > ?::timestamptz", payment.id, first.toString(),
                first.plusSeconds(3000).toString())).isOne();
    }

    @Test
    void newEvidenceResolvesAFindingAndItsReturnReopensTheSameOne() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        verifier.verify(Subject.payment(payment.id));

        sources.put(payment.transfer());
        verifier.verify(Subject.payment(payment.id));
        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL RESOLVED 1");
        assertThat(outcome(payment)).isEqualTo("MATCHED");

        sources.remove(payment.transfer().id());
        verifier.verify(Subject.payment(payment.id));
        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 2");
    }

    /** Local copies can be incomplete in ways that nobody knows about. */
    @Test
    void localCopiesAloneDoNotResolveAFinding() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        verifier.verify(Subject.payment(payment.id));
        projections.save(payment.transfer());

        verifier.check(Subject.payment(payment.id));

        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
    }

    @Test
    void consistentLocalCopiesNeedNoRequest() {
        TestPayment payment = TestPayment.completed("200.00", longAgo);
        projections.save(payment.snapshot());
        projections.save(payment.transfer());

        assertThat(verifier.check(Subject.payment(payment.id)).outcome()).isEqualTo(Outcome.MATCHED);
        assertThat(verifier.check(Subject.transaction(payment.transfer().id())).outcome())
                .isEqualTo(Outcome.MATCHED);

        assertThat(sources.requests("/")).isEmpty();
        assertThat(outcome(payment)).isEqualTo("MATCHED");
    }

    @Test
    void differenceInLocalCopiesIsOnlyAReasonToAsk() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        sources.put(payment.transfer());
        projections.save(payment.snapshot());

        assertThat(verifier.check(Subject.payment(payment.id)).outcome()).isEqualTo(Outcome.MATCHED);

        assertThat(findings(payment.id)).isEmpty();
    }

    @Test
    void newDifferenceIsPendingUntilTheGracePeriodIsOver() {
        TestPayment payment = put(TestPayment.completed("200.00", clock.instant()));

        Judgement early = verifier.verify(Subject.payment(payment.id));
        assertThat(early.outcome()).isEqualTo(Outcome.PENDING);
        assertThat(early.recheckAt()).isEqualTo(payment.snapshot().updatedAt().plus(properties.gracePeriod()));
        assertThat(findings(payment.id)).isEmpty();
        assertThat(outcome(payment)).isEqualTo("PENDING");

        clock.advance(properties.gracePeriod().plusSeconds(1));
        assertThat(verifier.verify(Subject.payment(payment.id)).outcome()).isEqualTo(Outcome.DISCREPANCY);
        assertThat(findings(payment.id)).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
    }

    @Test
    void differenceThatChangesWhileItIsExaminedIsNotConfirmed() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        // The transfer appears after the ledger was asked for the first time.
        sources.beforeAnswer("/related", () -> sources.beforeAnswer("/related",
                () -> sources.put(payment.transfer())));

        Judgement judgement = verifier.verify(Subject.payment(payment.id));

        assertThat(judgement.outcome()).isEqualTo(Outcome.PENDING);
        assertThat(judgement.recheckAt()).isNotNull();
        assertThat(findings(payment.id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/payments/", "/ledger/"})
    void unavailableServiceIsNoEvidence(String service) {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        projections.save(payment.snapshot());
        sources.fail(service);

        assertThatExceptionOfType(SourceUnavailableException.class)
                .isThrownBy(() -> verifier.check(Subject.payment(payment.id)))
                .extracting(SourceUnavailableException::service)
                .isEqualTo(service.equals("/ledger/") ? SourceService.LEDGER_SERVICE : SourceService.PAYMENT_SERVICE);

        assertThat(findings(payment.id)).isEmpty();
        assertThat(outcome(payment)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[{}]", "{\"status\": \"ok\"}", "[null]"})
    void unusableAnswerIsNoEvidence(String answer) {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        sources.answer("/related", answer);

        assertThatExceptionOfType(SourceUnavailableException.class)
                .isThrownBy(() -> verifier.verify(Subject.payment(payment.id)));

        assertThat(findings(payment.id)).isEmpty();
    }

    @Test
    void depositIsExpected() {
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", longAgo);
        sources.put(deposit);

        assertThat(verifier.verify(Subject.transaction(deposit.id())).outcome()).isEqualTo(Outcome.EXPECTED);
        assertThat(findings(deposit.id())).isEmpty();
    }

    @Test
    void exactlyReversedTransferFromBeforePaymentsExistedIsReportedWithLowSeverity() {
        LedgerSnapshot transfer = TestPayment.unknownTransfer("200.00", longAgo);
        LedgerSnapshot reversal = TestPayment.reversal(transfer);
        sources.put(transfer, reversal);

        verifier.verify(Subject.transaction(transfer.id()));
        verifier.verify(Subject.transaction(reversal.id()));

        assertThat(findings(transfer.id())).containsExactly("UNMATCHED_LEDGER_TRANSFER LOW CONFIRMED 1");
        assertThat(findings(reversal.id())).containsExactly("UNEXPECTED_REVERSAL LOW CONFIRMED 1");
        assertThat(database.count("reconciliation_findings", "root_id = ? AND reversed_exactly", transfer.id()))
                .isEqualTo(2);
    }

    @Test
    void transferIsNoLongerUnmatchedOnceAPaymentKnowsIt() {
        TestPayment payment = TestPayment.completed("200.00", longAgo);
        LedgerSnapshot transfer = payment.transfer();
        sources.put(transfer);
        verifier.verify(Subject.transaction(transfer.id()));
        assertThat(findings(transfer.id())).containsExactly("UNMATCHED_LEDGER_TRANSFER HIGH CONFIRMED 1");

        put(payment);
        verifier.verify(Subject.transaction(transfer.id()));

        assertThat(findings(transfer.id())).containsExactly("UNMATCHED_LEDGER_TRANSFER HIGH RESOLVED 1");
        assertThat(outcome(payment)).isEqualTo("MATCHED");
    }

    /** Whichever side is verified, a difference belongs to the payment and is recorded once. */
    @Test
    void differenceIsRecordedOnceWhicheverSideIsVerified() {
        TestPayment payment = put(TestPayment.of("6000.00", PaymentStatus.FRAUD_REVIEW, longAgo));
        LedgerSnapshot transfer = payment.transfer();
        sources.put(transfer);

        verifier.verify(Subject.transaction(transfer.id()));
        verifier.verify(Subject.payment(payment.id));

        assertThat(findings(payment.id)).containsExactly("HELD_PAYMENT_WITH_POSTING CRITICAL CONFIRMED 1");
        assertThat(findings(transfer.id())).isEmpty();
        assertThat(database.asOwner().queryForObject("SELECT outcome FROM ledger_snapshots "
                + "WHERE transaction_id = ?", String.class, transfer.id())).isEqualTo("DISCREPANCY");
    }

    @Test
    void refundMatchesItsReversal() {
        TestPayment payment = TestPayment.completed("200.00", longAgo);
        payment.refund(RefundStatus.REJECTED);
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);
        LedgerSnapshot reversal = payment.reversal(refund);
        put(payment);
        sources.put(payment.transfer(), reversal);

        assertThat(verifier.verify(Subject.transaction(reversal.id())).outcome()).isEqualTo(Outcome.MATCHED);
        assertThat(projections.findPayment(payment.id).orElseThrow().refunds()).hasSize(2);
    }

    @Test
    void twoPaymentsThatClaimOneTransactionAreInconclusive() {
        TestPayment first = put(TestPayment.completed("200.00", longAgo));
        LedgerSnapshot transfer = first.transfer();
        put(TestPayment.of("200.00", PaymentStatus.INITIATED, longAgo).completedAs(transfer.id()));
        sources.put(transfer);

        assertThat(verifier.verify(Subject.transaction(transfer.id())).outcome()).isEqualTo(Outcome.INCONCLUSIVE);
        assertThat(findings(transfer.id())).containsExactly("UNKNOWN_OR_INCONCLUSIVE MEDIUM CONFIRMED 1");
    }

    @Test
    void recordThatItsOwnServiceNoLongerKnowsIsReported() {
        TestPayment payment = TestPayment.of("200.00", PaymentStatus.REJECTED, longAgo);
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", longAgo);
        projections.save(payment.snapshot());
        projections.save(deposit);

        verifier.verify(Subject.payment(payment.id));
        verifier.verify(Subject.transaction(deposit.id()));

        assertThat(findings(payment.id)).containsExactly("UNKNOWN_OR_INCONCLUSIVE MEDIUM CONFIRMED 1");
        assertThat(findings(deposit.id())).containsExactly("UNKNOWN_OR_INCONCLUSIVE MEDIUM CONFIRMED 1");
    }

    @Test
    void verificationThatStartedEarlierDoesNotReplaceANewerResult() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        // While the first verification waits for its second look, another one finds the transfer.
        sources.beforeAnswer("/related", () -> sources.beforeAnswer("/related", () -> {
            clock.advance(Duration.ofSeconds(5));
            sources.put(payment.transfer());
            verifier.verify(Subject.payment(payment.id));
            sources.remove(payment.transfer().id());
        }));

        verifier.verify(Subject.payment(payment.id));

        assertThat(findings(payment.id)).isEmpty();
        assertThat(outcome(payment)).isEqualTo("MATCHED");
    }

    @Test
    void inconsistentLedgerIsReportedAndResolved() {
        UUID account = UUID.randomUUID();
        sources.integrity("customerLiabilities", "990.00", "balanceDiscrepancies",
                "[{\"ledgerAccountId\": \"" + account + "\", \"recordedBalance\": 90.00, \"journalBalance\": 100.00}]",
                "unbalancedTransactions", "[{\"transactionId\": \"" + UUID.randomUUID()
                        + "\", \"debits\": 50.00, \"credits\": 40.00}]",
                "negativeBalances", "[{\"ledgerAccountId\": \"" + account + "\", \"balance\": -3.00}]");

        verifier.verify(Subject.LEDGER);
        assertThat(findings(Subject.LEDGER.id())).containsExactlyInAnyOrder(
                "BALANCE_PROJECTION_MISMATCH CRITICAL CONFIRMED 1", "UNBALANCED_JOURNAL CRITICAL CONFIRMED 1",
                "NEGATIVE_CUSTOMER_BALANCE CRITICAL CONFIRMED 1", "FUNDING_MISMATCH CRITICAL CONFIRMED 1");

        sources.integrity("truncated", "true");
        verifier.verify(Subject.LEDGER);
        assertThat(findings(Subject.LEDGER.id())).allMatch(finding -> finding.endsWith("CONFIRMED 1"));

        sources.integrity();
        verifier.verify(Subject.LEDGER);
        assertThat(findings(Subject.LEDGER.id())).hasSize(4).allMatch(finding -> finding.endsWith("RESOLVED 1"));
    }

    @Test
    void workerVerifiesOnlyWhatIsDue() {
        TestPayment due = put(TestPayment.completed("200.00", longAgo));
        TestPayment later = put(TestPayment.completed("200.00", longAgo));
        queue.add(Subject.payment(due.id), clock.instant());
        queue.add(Subject.payment(later.id), clock.instant().plusSeconds(60));

        worker.verifyDueSubjects();

        assertThat(findings(due.id)).hasSize(1);
        assertThat(findings(later.id)).isEmpty();
        assertThat(waiting()).containsExactly(later.id);
    }

    @Test
    void workerTriesAgainAfterAnOutage() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        queue.add(Subject.payment(payment.id), clock.instant());
        sources.fail("/ledger/");

        worker.verifyDueSubjects();
        assertThat(waiting()).containsExactly(payment.id);
        assertThat(findings(payment.id)).isEmpty();

        sources.restore();
        sources.put(payment.transfer());
        clock.advance(properties.retryDelay());
        worker.verifyDueSubjects();
        assertThat(waiting()).isEmpty();
        assertThat(outcome(payment)).isEqualTo("MATCHED");
    }

    @Test
    void workerLooksAgainWhenTheGracePeriodEnds() {
        TestPayment payment = put(TestPayment.completed("200.00", clock.instant()));
        queue.add(Subject.payment(payment.id), clock.instant());

        worker.verifyDueSubjects();
        assertThat(findings(payment.id)).isEmpty();
        clock.advance(properties.gracePeriod().plusSeconds(1));
        worker.verifyDueSubjects();

        assertThat(findings(payment.id)).hasSize(1);
        assertThat(waiting()).isEmpty();
    }

    /** The change may have happened after the worker had read the records. */
    @Test
    void changeDuringAVerificationIsVerifiedAgain() {
        TestPayment payment = put(TestPayment.completed("200.00", longAgo));
        queue.add(Subject.payment(payment.id), clock.instant());
        sources.beforeAnswer("/related", () -> queue.add(Subject.payment(payment.id), clock.instant().plusSeconds(60)));

        worker.verifyDueSubjects();

        assertThat(waiting()).containsExactly(payment.id);
    }

    private TestPayment put(TestPayment payment) {
        sources.put(payment.snapshot());
        return payment;
    }

    private List<String> findings(UUID subject) {
        return database.asOwner().queryForList("SELECT finding_type || ' ' || severity || ' ' || status || ' ' "
                + "|| occurrences FROM reconciliation_findings WHERE subject_id = ?", String.class, subject);
    }

    private List<UUID> waiting() {
        return database.asOwner().queryForList("SELECT subject_id FROM verification_queue", UUID.class);
    }

    private String outcome(TestPayment payment) {
        return database.asOwner().queryForObject("SELECT outcome FROM payment_snapshots WHERE payment_id = ?",
                String.class, payment.id);
    }
}
