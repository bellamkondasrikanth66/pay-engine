package com.payengine.reconciliation.finding;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.projection.Subject;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class FindingApiIT {

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private Verifier verifier;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private TestPayment missing;

    private LedgerSnapshot unmatched;

    @BeforeEach
    void findDifferences() {
        sources.reset();
        database.clear();
        Instant longAgo = clock.instant().minus(Duration.ofDays(1));
        missing = TestPayment.completed("300.00", longAgo);
        // Two findings about the money of one payment.
        missing.refund(RefundStatus.COMPLETED);
        sources.put(missing.snapshot());
        verifier.verify(Subject.payment(missing.id));
        clock.advance(Duration.ofMinutes(1));
        unmatched = TestPayment.unknownTransfer("50.00", longAgo);
        LedgerSnapshot reversal = TestPayment.reversal(unmatched);
        sources.put(unmatched, reversal);
        verifier.verify(Subject.transaction(unmatched.id()));
        verifier.verify(Subject.transaction(reversal.id()));
    }

    @Test
    void findingShowsWhatWasExpectedAndObserved() {
        String id = api.read("/findings?type=MISSING_LEDGER_POSTING").get("$.content[0].id");

        Response finding = api.read("/findings/{id}", id).assertStatus(200);

        assertThat(finding.<String>get("$.status")).isEqualTo("CONFIRMED");
        assertThat(finding.<String>get("$.severity")).isEqualTo("CRITICAL");
        assertThat(finding.<String>get("$.subject.type")).isEqualTo("PAYMENT");
        assertThat(finding.<String>get("$.paymentId")).isEqualTo(missing.id.toString());
        assertThat(finding.<String>get("$.expected")).startsWith("Transfer of 300.00 USD");
        assertThat(finding.<String>get("$.observed")).isEqualTo("No transaction for this payment");
        assertThat(finding.<String>get("$.evidence")).contains(missing.id.toString());
        assertThat(finding.<Double>get("$.amount")).isEqualTo(300.0);
        assertThat(finding.<Boolean>get("$.acknowledgeable")).isFalse();
        assertThat(finding.body()).doesNotContain(missing.source.toString());
    }

    @Test
    void findingsAreFilteredAndSorted() {
        assertThat(types("")).hasSize(4);
        assertThat(types("?severity=LOW")).containsExactlyInAnyOrder("UNMATCHED_LEDGER_TRANSFER",
                "UNEXPECTED_REVERSAL");
        assertThat(types("?paymentReference=" + missing.reference())).containsExactlyInAnyOrder(
                "MISSING_LEDGER_POSTING", "MISSING_REVERSAL");
        assertThat(types("?paymentId=" + missing.id)).hasSize(2);
        assertThat(types("?ledgerTransactionId=" + unmatched.id())).containsExactly("UNMATCHED_LEDGER_TRANSFER");
        assertThat(types("?status=RESOLVED")).isEmpty();
        assertThat(types("?from=" + clock.instant().minusSeconds(1))).hasSize(2);
        assertThat(types("?to=" + clock.instant().minusSeconds(1))).hasSize(2);
        assertThat(types("?sort=amount,asc&size=2")).containsExactlyInAnyOrder("UNMATCHED_LEDGER_TRANSFER",
                "UNEXPECTED_REVERSAL");
        assertThat(types("?size=3&page=1")).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "page=-1", "sort=id", "type=OTHER", "severity=1", "paymentId=1",
            "from=2026-01-02T00:00:00Z&to=2026-01-01T00:00:00Z"})
    void invalidFilterIsRefused(String query) {
        api.read("/findings?" + query).assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
    }

    @Test
    void unknownFindingIsNotFound() {
        api.read("/findings/{id}", UUID.randomUUID()).assertProblem(404, "FINDING_NOT_FOUND");
    }

    /** The payment of 300 has two findings, and so does the transfer of 50. */
    @Test
    void summaryCountsMoneyOnce() {
        Response summary = api.read("/summary").assertStatus(200);

        assertThat(summary.<Integer>get("$.confirmedDiscrepancies")).isEqualTo(4);
        assertThat(summary.<Integer>get("$.highSeverityFindings")).isEqualTo(2);
        assertThat(summary.<Integer>get("$.openCases")).isEqualTo(4);
        assertThat(summary.<List<Double>>get("$.amountsUnderInvestigation[*].amount")).containsExactly(350.0);
        assertThat(summary.<Object>get("$.lastSuccessfulRunAt")).isNull();
        assertThat(summary.<Object>get("$.ledger")).isNull();

        api.act(api.read("/cases?type=UNMATCHED_LEDGER_TRANSFER").get("$.content[0].id"), "acknowledgement")
                .assertStatus(200);
        Response later = api.read("/summary");
        assertThat(later.<Integer>get("$.acknowledgedExceptions")).isOne();
        assertThat(later.<Integer>get("$.confirmedDiscrepancies")).isEqualTo(3);
        assertThat(later.<Integer>get("$.openCases")).isEqualTo(3);
    }

    @Test
    void summaryDescribesExaminedRecords() {
        Instant longAgo = clock.instant().minus(Duration.ofDays(1));
        TestPayment refunded = TestPayment.completed("20.00", longAgo);
        LedgerSnapshot reversal = refunded.reversal(refunded.refund(RefundStatus.COMPLETED));
        sources.put(refunded.snapshot());
        sources.put(refunded.transfer(), reversal);
        TestPayment held = TestPayment.of("6000.00", PaymentStatus.FRAUD_REVIEW, longAgo);
        TestPayment open = TestPayment.of("7.00", PaymentStatus.PROCESSING, longAgo);
        sources.put(held.snapshot());
        sources.put(open.snapshot());
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", longAgo);
        sources.put(deposit);
        List.of(Subject.payment(refunded.id), Subject.payment(held.id), Subject.payment(open.id),
                Subject.transaction(refunded.transfer().id()), Subject.transaction(reversal.id()),
                Subject.transaction(deposit.id()), Subject.LEDGER).forEach(verifier::verify);

        Response summary = api.read("/summary");

        assertThat(summary.<Integer>get("$.paymentsExamined")).isEqualTo(4);
        assertThat(summary.<Integer>get("$.ledgerTransactionsExamined")).isEqualTo(5);
        assertThat(summary.<Integer>get("$.matchedPayments")).isOne();
        assertThat(summary.<Integer>get("$.matchedReversals")).isOne();
        assertThat(summary.<Integer>get("$.expectedWithoutCounterpart")).isEqualTo(2);
        assertThat(summary.<Integer>get("$.pendingVerification")).isOne();
        assertThat(summary.<Boolean>get("$.ledger.consistent")).isTrue();
        assertThat(summary.<Double>get("$.ledger.systemFunding")).isEqualTo(1000.0);
    }

    private List<String> types(String query) {
        return api.read("/findings" + query).assertStatus(200).get("$.content[*].type");
    }
}
