package com.payengine.reconciliation.summary;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.observability.Measurements;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.VerificationQueue;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.ReconciliationTestClient.Response;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.reconciliation.verification.Verifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** Everything is counted exactly once, as what it is. */
@IntegrationTest
class SummaryIT {

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private Verifier verifier;

    @Autowired
    private Projections projections;

    @Autowired
    private VerificationQueue queue;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    @Autowired
    private Measurements measurements;

    private Instant longAgo;

    @BeforeEach
    void reset() {
        sources.reset();
        database.clear();
        longAgo = clock.instant().minus(Duration.ofDays(1));
    }

    /** It used to be counted as a confirmed discrepancy and as pending at the same time. */
    @Test
    void inconclusiveRecordIsCountedOnlyAsInconclusive() {
        unknownDeposit("100.00");
        unknownDeposit("50.00");

        Response summary = api.read("/summary");

        assertCounts(summary, 0, 2, 0, 0);
        assertThat(summary.<Integer>get("$.highSeverityFindings")).isZero();
        assertThat(summary.<Integer>get("$.openCases")).isEqualTo(2);
        assertThat(amounts(summary, "amountsUnderInvestigation")).isEmpty();
        assertThat(amounts(summary, "inconclusiveAmounts")).containsExactly(150.0);
        assertThat(api.read("/findings?category=INCONCLUSIVE").<Integer>get("$.totalElements")).isEqualTo(2);
        assertThat(api.read("/findings?category=FINANCIAL_DISCREPANCY").<Integer>get("$.totalElements")).isZero();
    }

    @Test
    void onlyRecordsThatWaitForAVerificationArePending() {
        TestPayment matched = matchingPayment("10.00");
        TestPayment changed = matchingPayment("20.00");
        TestPayment unfinished = TestPayment.of("30.00", PaymentStatus.PROCESSING, longAgo);
        sources.put(unfinished.snapshot());
        verifier.verify(Subject.payment(unfinished.id));
        TestPayment neverCompared = TestPayment.completed("40.00", longAgo);
        projections.saveFromEvent(neverCompared.snapshot());
        UUID inconclusive = unknownDeposit("50.00");
        assertCounts(api.read("/summary"), 0, 1, 2, 0);

        // A new event about a record makes its earlier result outdated, but not its finding.
        queue.add(Subject.payment(changed.id), clock.instant().plusSeconds(60));
        queue.add(Subject.transaction(inconclusive), clock.instant().plusSeconds(60));

        Response summary = api.read("/summary");
        assertCounts(summary, 0, 1, 3, 0);
        assertThat(measurements.gauge("payengine.reconciliation.queue.pending")).isGreaterThanOrEqualTo(2);
        assertThat(measurements.gauge("payengine.reconciliation.last.success")).as("no run so far").isNaN();
        assertThat(summary.<Integer>get("$.matchedPayments")).isOne();
        assertThat(api.read("/findings").<Integer>get("$.totalElements")).isOne();
        assertThat(matched.id).isNotEqualTo(changed.id);
    }

    @Test
    void everyKindOfFindingHasItsOwnCountAndAmount() {
        TestPayment missing = TestPayment.completed("300.00", longAgo);
        sources.put(missing.snapshot());
        verifier.verify(Subject.payment(missing.id));
        unknownDeposit("100.00");
        LedgerSnapshot transfer = TestPayment.unknownTransfer("50.00", longAgo);
        LedgerSnapshot reversal = TestPayment.reversal(transfer);
        sources.put(transfer, reversal);
        verifier.verify(Subject.transaction(transfer.id()));
        verifier.verify(Subject.transaction(reversal.id()));

        Response before = api.read("/summary");
        assertCounts(before, 3, 1, 0, 0);
        assertThat(before.<Integer>get("$.highSeverityFindings")).isOne();
        assertThat(measurements.gauge("payengine.reconciliation.findings", "category", "FINANCIAL_DISCREPANCY"))
                .isEqualTo(3);
        assertThat(measurements.gauge("payengine.reconciliation.findings", "category", "INCONCLUSIVE")).isEqualTo(1);
        assertThat(measurements.gauge("payengine.reconciliation.findings.severe")).isEqualTo(1);
        assertThat(amounts(before, "amountsUnderInvestigation")).containsExactly(350.0);

        // The reversal is still unexplained, and it is about the same money.
        acknowledge("UNMATCHED_LEDGER_TRANSFER");
        Response half = api.read("/summary");
        assertCounts(half, 2, 1, 0, 1);
        assertThat(amounts(half, "amountsUnderInvestigation")).containsExactly(350.0);
        assertThat(amounts(half, "acknowledgedExceptionAmounts")).isEmpty();

        acknowledge("UNEXPECTED_REVERSAL");
        sources.put(missing.transfer());
        verifier.verify(Subject.payment(missing.id));
        verifier.verify(Subject.transaction(missing.transfer().id()));
        Response after = api.read("/summary");
        assertCounts(after, 0, 1, 0, 2);
        assertThat(measurements.gauge("payengine.reconciliation.findings", "category", "FINANCIAL_DISCREPANCY"))
                .isZero();
        assertThat(measurements.gauge("payengine.reconciliation.findings", "category", "HISTORICAL_EXCEPTION"))
                .isEqualTo(2);
        assertThat(measurements.gauge("payengine.reconciliation.cases.open")).isEqualTo(1);
        assertThat(amounts(after, "amountsUnderInvestigation")).isEmpty();
        assertThat(amounts(after, "inconclusiveAmounts")).containsExactly(100.0);
        assertThat(amounts(after, "acknowledgedExceptionAmounts")).containsExactly(50.0);
        assertThat(List.of(after.<Integer>get("$.openCases"), after.<Integer>get("$.resolvedCases"),
                after.<Integer>get("$.acknowledgedCases"))).containsExactly(1, 1, 2);
        assertThat(api.read("/findings").<List<String>>get("$.content[*].category")).containsExactlyInAnyOrder(
                "RESOLVED", "INCONCLUSIVE", "HISTORICAL_EXCEPTION", "HISTORICAL_EXCEPTION");
    }

    private void acknowledge(String type) {
        api.act(api.read("/cases?type=" + type).get("$.content[0].id"), "acknowledgement").assertStatus(200);
    }

    /** An event reported it, but the ledger does not know it. */
    private UUID unknownDeposit(String amount) {
        LedgerSnapshot deposit = TestPayment.deposit(amount, longAgo);
        projections.saveFromEvent(deposit, UUID.randomUUID());
        verifier.verify(Subject.transaction(deposit.id()));
        return deposit.id();
    }

    private TestPayment matchingPayment(String amount) {
        TestPayment payment = TestPayment.completed(amount, longAgo);
        sources.put(payment.snapshot());
        sources.put(payment.transfer());
        verifier.verify(Subject.payment(payment.id));
        verifier.verify(Subject.transaction(payment.transfer().id()));
        return payment;
    }

    private static void assertCounts(Response summary, int confirmed, int inconclusive, int pending,
            int acknowledged) {
        assertThat(List.of(summary.<Integer>get("$.confirmedDiscrepancies"),
                summary.<Integer>get("$.inconclusiveRecords"), summary.<Integer>get("$.pendingVerification"),
                summary.<Integer>get("$.acknowledgedExceptions"))).as("confirmed, inconclusive, pending, acknowledged")
                .containsExactly(confirmed, inconclusive, pending, acknowledged);
    }

    private static List<Double> amounts(Response summary, String field) {
        return summary.get("$." + field + "[*].amount");
    }
}
