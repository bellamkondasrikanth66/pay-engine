package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.source.LedgerIntegrity;
import com.payengine.reconciliation.source.LedgerIntegrity.BalanceDiscrepancy;
import com.payengine.reconciliation.source.LedgerIntegrity.NegativeBalance;
import com.payengine.reconciliation.source.LedgerIntegrity.UnbalancedTransaction;
import com.payengine.reconciliation.support.TestPayment;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class LedgerRulesTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private final LedgerSnapshot transfer = TestPayment.unknownTransfer("200.00", NOW);

    @Test
    void depositNeedsNoPayment() {
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", NOW);

        assertThat(LedgerRules.judgeUnclaimed(deposit, List.of(deposit)))
                .isEqualTo(new Comparison(Outcome.EXPECTED, List.of()));
    }

    @Test
    void transferWithoutPaymentIsUnmatched() {
        Discrepancy found = judge(transfer, transfer);

        assertThat(found.type()).isEqualTo(DiscrepancyType.UNMATCHED_LEDGER_TRANSFER);
        assertThat(found.severity()).isEqualTo(Severity.HIGH);
        assertThat(found.reversedExactly()).isFalse();
        assertThat(found.paymentId()).isNull();
    }

    /** What the two transfers from before the payment service existed look like. */
    @Test
    void exactlyReversedTransferIsLessSevereButStillReported() {
        LedgerSnapshot reversal = TestPayment.reversal(transfer);

        Discrepancy first = judge(transfer, transfer, reversal);
        Discrepancy second = judge(reversal, transfer, reversal);

        assertThat(List.of(first, second)).extracting(Discrepancy::type, Discrepancy::severity,
                Discrepancy::reversedExactly, Discrepancy::rootId).containsExactly(
                tuple(DiscrepancyType.UNMATCHED_LEDGER_TRANSFER, Severity.LOW, true, transfer.id()),
                tuple(DiscrepancyType.UNEXPECTED_REVERSAL, Severity.LOW, true, transfer.id()));
    }

    @Test
    void reversalOfOnlyAPartIsNoReasonForLowSeverity() {
        LedgerSnapshot partial = TestPayment.reversal(transfer, UUID.randomUUID(), UUID.randomUUID(), "150.00");

        assertThat(judge(transfer, transfer, partial).severity()).isEqualTo(Severity.HIGH);
        assertThat(judge(partial, transfer, partial).severity()).isEqualTo(Severity.HIGH);
    }

    @Test
    void twoReversalsAreNoReasonForLowSeverity() {
        LedgerSnapshot first = TestPayment.reversal(transfer);
        LedgerSnapshot second = TestPayment.reversal(transfer);

        assertThat(judge(transfer, transfer, first, second).reversedExactly()).isFalse();
    }

    @Test
    void reversedDepositAndUnknownOriginalStaySevere() {
        LedgerSnapshot deposit = TestPayment.deposit("1000.00", NOW);
        LedgerSnapshot reversal = TestPayment.reversal(deposit);

        assertThat(judge(reversal, deposit, reversal).severity()).isEqualTo(Severity.HIGH);
        assertThat(judge(reversal, reversal).severity()).isEqualTo(Severity.HIGH);
    }

    @Test
    void consistentLedgerHasNoFindings() {
        assertThat(LedgerRules.judge(integrity("1000.00", "1000.00", List.of(), List.of(), List.of()))).isEmpty();
    }

    @Test
    void everyInternalInconsistencyIsReported() {
        UUID account = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID transaction = UUID.randomUUID();

        List<Discrepancy> found = LedgerRules.judge(integrity("1000.00", "990.00",
                List.of(new BalanceDiscrepancy(account, UUID.randomUUID(), money("90.00"), money("100.00")),
                        new BalanceDiscrepancy(other, UUID.randomUUID(), null, money("5.00"))),
                List.of(new UnbalancedTransaction(transaction, money("50.00"), money("40.00"))),
                List.of(new NegativeBalance(account, UUID.randomUUID(), money("-3.00")))));

        assertThat(found).extracting(Discrepancy::type, Discrepancy::itemId, item -> item.amount().toPlainString())
                .containsExactly(tuple(DiscrepancyType.BALANCE_PROJECTION_MISMATCH, account, "10.00"),
                        tuple(DiscrepancyType.BALANCE_PROJECTION_MISMATCH, other, "5.00"),
                        tuple(DiscrepancyType.UNBALANCED_JOURNAL, transaction, "10.00"),
                        tuple(DiscrepancyType.NEGATIVE_CUSTOMER_BALANCE, account, "3.00"),
                        tuple(DiscrepancyType.FUNDING_MISMATCH, new UUID(0, 0), "10.00"));
        assertThat(found).allMatch(item -> item.severity() == Severity.CRITICAL);
    }

    private static Discrepancy judge(LedgerSnapshot transaction, LedgerSnapshot... related) {
        Comparison comparison = LedgerRules.judgeUnclaimed(transaction, List.of(related));
        assertThat(comparison.outcome()).isEqualTo(Outcome.DISCREPANCY);
        assertThat(comparison.discrepancies()).hasSize(1);
        return comparison.discrepancies().getFirst();
    }

    private static LedgerIntegrity integrity(String funding, String liabilities, List<BalanceDiscrepancy> balances,
            List<UnbalancedTransaction> unbalanced, List<NegativeBalance> negative) {
        return new LedgerIntegrity(2L, 1L, money(funding), money(liabilities), "USD", balances, unbalanced, negative,
                false);
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}
