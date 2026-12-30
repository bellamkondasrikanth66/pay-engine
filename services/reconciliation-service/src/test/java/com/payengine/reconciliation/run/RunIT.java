package com.payengine.reconciliation.run;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.RefundStatus;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a run finds, and what it says about things it could not examine. Pages have three records. */
@IntegrationTest
class RunIT {

    @Autowired
    private RunStore runs;

    @Autowired
    private RunWorker worker;

    @Autowired
    private RunProperties properties;

    @Autowired
    private Projections projections;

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
        database.clear();
        longAgo = clock.instant().minus(Duration.ofDays(1));
    }

    @Test
    void fullRunExaminesEveryRecordOnce() {
        IntStream.range(0, 7).forEach(i -> putMatching("200.00", longAgo.plusSeconds(i)));
        TestPayment refunded = TestPayment.completed("50.00", longAgo);
        sources.put(refunded.reversal(refunded.refund(RefundStatus.COMPLETED)), refunded.transfer());
        sources.put(refunded.snapshot());
        sources.put(TestPayment.of("6000.00", PaymentStatus.FRAUD_REVIEW, longAgo).snapshot());
        sources.put(TestPayment.of("9.00", PaymentStatus.REJECTED, longAgo).snapshot());
        sources.put(TestPayment.deposit("10000.00", longAgo));

        ReconciliationRun run = complete(RunType.FULL);

        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.result()).isEqualTo(RunResult.CLEAN);
        assertThat(run.phase()).isEqualTo(RunPhase.DONE);
        assertThat(List.of(run.paymentsScanned(), run.paymentsExamined())).containsOnly(10);
        assertThat(List.of(run.transactionsScanned(), run.transactionsExamined())).containsOnly(10);
        assertThat(run.matched()).isEqualTo(17);
        assertThat(run.expected()).isEqualTo(3);
        assertThat(run.notExamined()).isZero();
        assertThat(database.count("payment_snapshots", "outcome IN ('MATCHED', 'EXPECTED')")).isEqualTo(10);
        assertThat(database.count("ledger_integrity", "consistent")).isOne();
    }

    /** They were posted before the payment service existed and before there were any events. */
    @Test
    void historicalTransactionsWithoutEventsAreExplainedAndNotHidden() {
        LedgerSnapshot transfer = TestPayment.unknownTransfer("200.00", longAgo);
        sources.put(transfer, TestPayment.reversal(transfer), TestPayment.deposit("1000.00", longAgo));

        ReconciliationRun run = complete(RunType.FULL);

        assertThat(run.result()).isEqualTo(RunResult.DISCREPANCIES);
        assertThat(run.discrepancies()).isEqualTo(2);
        assertThat(run.expected()).isOne();
        assertThat(run.openFindings()).isEqualTo(2);
        assertThat(findings()).containsExactly("UNEXPECTED_REVERSAL LOW CONFIRMED 1",
                "UNMATCHED_LEDGER_TRANSFER LOW CONFIRMED 1");
    }

    @Test
    void repeatedRunsDoNotDuplicateFindings() {
        sources.put(TestPayment.completed("200.00", longAgo).snapshot());

        complete(RunType.FULL);
        clock.advance(Duration.ofHours(1));
        complete(RunType.FULL);
        clock.advance(Duration.ofHours(1));
        ReconciliationRun last = complete(RunType.INCREMENTAL);

        assertThat(findings()).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
        assertThat(last.result()).isEqualTo(RunResult.DISCREPANCIES);
    }

    @Test
    void incrementalRunRepeatsOnlyTheOverlap() {
        putMatching("200.00", longAgo);
        ReconciliationRun first = complete(RunType.INCREMENTAL);
        assertThat(first.scanFrom()).isNull();
        clock.advance(Duration.ofHours(1));
        putMatching("300.00", clock.instant().minusSeconds(600));

        ReconciliationRun second = complete(RunType.INCREMENTAL);

        assertThat(second.scanFrom()).isEqualTo(first.cutoff().minus(properties.overlap()));
        assertThat(second.paymentsExamined()).isOne();
        assertThat(second.transactionsExamined()).isOne();
        assertThat(second.result()).isEqualTo(RunResult.CLEAN);
    }

    /** Otherwise an old finding would stay open forever, or be hidden by newer clean runs. */
    @Test
    void incrementalRunVerifiesOpenFindingsAgain() {
        TestPayment payment = TestPayment.completed("200.00", longAgo);
        sources.put(payment.snapshot());
        complete(RunType.FULL);
        clock.advance(Duration.ofHours(1));

        ReconciliationRun stillOpen = complete(RunType.INCREMENTAL);
        assertThat(stillOpen.paymentsExamined()).isZero();
        assertThat(stillOpen.findingsRechecked()).isOne();
        assertThat(stillOpen.result()).isEqualTo(RunResult.DISCREPANCIES);

        sources.put(payment.transfer());
        clock.advance(Duration.ofHours(1));
        assertThat(complete(RunType.INCREMENTAL).result()).isEqualTo(RunResult.CLEAN);
        assertThat(findings()).containsExactly("MISSING_LEDGER_POSTING CRITICAL RESOLVED 1");
    }

    @Test
    void unavailableLedgerInterruptsTheRunWithoutInventingFindings() {
        IntStream.range(0, 4).forEach(i -> putMatching("200.00", longAgo.plusSeconds(i)));
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        sources.fail("/ledger/");

        worker.work();

        ReconciliationRun interrupted = find(id);
        assertThat(interrupted.status()).isEqualTo(RunStatus.INTERRUPTED);
        assertThat(interrupted.result()).isNull();
        assertThat(interrupted.errorCode()).isEqualTo("LEDGER_SERVICE_UNAVAILABLE");
        assertThat(interrupted.phase()).isEqualTo(RunPhase.LEDGER_SCAN);
        assertThat(interrupted.paymentsScanned()).isEqualTo(4);
        assertThat(findings()).isEmpty();

        sources.restore();
        worker.work();
        assertThat(find(id).status()).as("before the delay is over").isEqualTo(RunStatus.INTERRUPTED);
        clock.advance(properties.retryDelay());
        int scans = sources.requests("/payments/verification?").size();
        worker.work();

        ReconciliationRun completed = find(id);
        assertThat(completed.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(completed.result()).isEqualTo(RunResult.CLEAN);
        assertThat(completed.errorCode()).isNull();
        assertThat(completed.matched()).isEqualTo(8);
        assertThat(sources.requests("/payments/verification?")).as("payments are not read again").hasSize(scans);
    }

    @Test
    void scanContinuesWithThePageThatFailed() {
        IntStream.range(0, 7).forEach(i -> putMatching("200.00", longAgo.plusSeconds(i)));
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        // The first page succeeds and the second one does not.
        sources.beforeAnswer("/transactions", () -> sources.beforeAnswer("/transactions",
                () -> sources.fail("/ledger/")));

        worker.work();
        assertThat(find(id).transactionsScanned()).isEqualTo(3);
        assertThat(find(id).cursor()).isNotNull();
        sources.restore();
        clock.advance(properties.retryDelay());
        worker.work();

        assertThat(find(id).transactionsScanned()).isEqualTo(7);
        assertThat(find(id).matched()).isEqualTo(14);
        assertThat(sources.requests("/ledger/verification/transactions?")
                .stream().filter(request -> !request.contains("after="))).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/payments/", "/ledger/"})
    void runThatGivesUpIsNeverReportedAsClean(String service) {
        putMatching("200.00", longAgo);
        projections.save(TestPayment.completed("300.00", longAgo).snapshot());
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        sources.fail(service);

        for (int i = 0; i < properties.maxAttempts(); i++) {
            worker.work();
            clock.advance(properties.retryDelay());
        }

        ReconciliationRun run = find(id);
        assertThat(run.status()).isEqualTo(RunStatus.PARTIAL);
        assertThat(run.result()).isEqualTo(RunResult.INCOMPLETE);
        assertThat(run.notExamined()).isPositive();
        assertThat(run.paymentsExamined() + run.transactionsExamined()).isZero();
        assertThat(findings()).isEmpty();
    }

    /** The scans succeed, but the difference they show cannot be confirmed. */
    @Test
    void outageDuringTheComparisonIsNoEvidenceEither() {
        putMatching("200.00", longAgo);
        sources.put(TestPayment.completed("300.00", longAgo).snapshot());
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        sources.fail("/related");

        for (int i = 0; i < properties.maxAttempts(); i++) {
            worker.work();
            clock.advance(properties.retryDelay());
        }

        assertThat(find(id).status()).isEqualTo(RunStatus.PARTIAL);
        assertThat(find(id).phase()).isEqualTo(RunPhase.PAYMENT_CHECK);
        assertThat(find(id).notExamined()).isEqualTo(2);
        assertThat(findings()).isEmpty();

        // The next run covers what this one missed, because it starts from the latest complete run.
        sources.restore();
        assertThat(complete(RunType.INCREMENTAL).result()).isEqualTo(RunResult.DISCREPANCIES);
        assertThat(findings()).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
    }

    @Test
    void newDifferenceLeavesTheRunUndecidedAndIsVerifiedLater() {
        TestPayment payment = TestPayment.completed("200.00", clock.instant().minusSeconds(10));
        sources.put(payment.snapshot());

        ReconciliationRun run = complete(RunType.FULL);

        assertThat(run.result()).isEqualTo(RunResult.UNDECIDED_RECORDS);
        assertThat(run.pending()).isOne();
        assertThat(findings()).isEmpty();
        assertThat(database.count("verification_queue", "subject_id = ?", payment.id)).isOne();
    }

    @Test
    void recordsThatAServiceNoLongerReturnsAreNoticedByAFullRun() {
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", longAgo);
        projections.save(deposit);
        putMatching("200.00", longAgo);

        assertThat(complete(RunType.INCREMENTAL).result()).isEqualTo(RunResult.CLEAN);
        ReconciliationRun full = complete(RunType.FULL);

        assertThat(full.transactionsScanned()).isOne();
        assertThat(full.transactionsExamined()).isEqualTo(2);
        assertThat(full.inconclusive()).isOne();
        assertThat(full.result()).isEqualTo(RunResult.DISCREPANCIES);
        assertThat(findings()).containsExactly("UNKNOWN_OR_INCONCLUSIVE MEDIUM CONFIRMED 1");
    }

    @Test
    void transferThatDisappearedFromTheLedgerIsMissingFromItsPayment() {
        TestPayment payment = TestPayment.completed("200.00", longAgo);
        sources.put(payment.snapshot());
        sources.put(payment.transfer());
        assertThat(complete(RunType.FULL).result()).isEqualTo(RunResult.CLEAN);

        sources.remove(payment.transfer().id());
        ReconciliationRun run = complete(RunType.FULL);

        assertThat(run.discrepancies()).isEqualTo(2);
        assertThat(findings()).containsExactly("MISSING_LEDGER_POSTING CRITICAL CONFIRMED 1");
    }

    @Test
    void inconsistentLedgerIsADiscrepancyEvenIfEveryPaymentMatches() {
        putMatching("200.00", longAgo);
        sources.integrity("customerLiabilities", "990.00");

        ReconciliationRun run = complete(RunType.FULL);

        assertThat(run.discrepancies()).isZero();
        assertThat(run.result()).isEqualTo(RunResult.DISCREPANCIES);
        assertThat(findings()).containsExactly("FUNDING_MISMATCH CRITICAL CONFIRMED 1");
    }

    @Test
    void unexpectedErrorIsRetriedAndThenReportedAsFailure() {
        putMatching("200.00", longAgo);
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        database.failOnInsert("ledger_snapshots", "TRUE");
        try {
            for (int i = 0; i < properties.maxAttempts(); i++) {
                worker.work();
                clock.advance(properties.retryDelay());
            }
        }
        finally {
            database.stopFailing();
        }

        assertThat(find(id).status()).isEqualTo(RunStatus.FAILED);
        assertThat(find(id).result()).isEqualTo(RunResult.INCOMPLETE);
        assertThat(find(id).errorCode()).isEqualTo("UNEXPECTED_ERROR");
        assertThat(find(id).errorDetail()).doesNotContain("injected");
        assertThat(find(id).transactionsScanned()).isZero();
    }

    /** Even a bug could not store a result that looks better than the run was. */
    @ParameterizedTest
    @ValueSource(strings = {"result = 'CLEAN', not_examined = 1", "result = 'CLEAN', open_findings = 1",
            "result = 'CLEAN', acknowledged_findings = 1", "status = 'PARTIAL', error_code = 'X'",
            "matched = matched + 1", "result = NULL"})
    void databaseRefusesMisleadingResults(String change) {
        putMatching("200.00", longAgo);
        UUID id = complete(RunType.FULL).id();

        assertThatThrownBy(() -> database.asService().update(
                "UPDATE reconciliation_runs SET " + change + " WHERE id = ?", id))
                .hasMessageContaining("ck_reconciliation_runs_");
    }

    private ReconciliationRun complete(RunType type) {
        UUID id = runs.create(type, null, null).orElseThrow();
        worker.work();
        return find(id);
    }

    private ReconciliationRun find(UUID id) {
        return runs.find(id).orElseThrow();
    }

    private void putMatching(String amount, Instant createdAt) {
        TestPayment payment = TestPayment.completed(amount, createdAt);
        sources.put(payment.snapshot());
        sources.put(payment.transfer());
    }

    private List<String> findings() {
        return database.asOwner().queryForList("SELECT finding_type || ' ' || severity || ' ' || status || ' ' "
                + "|| occurrences FROM reconciliation_findings ORDER BY 1", String.class);
    }
}
