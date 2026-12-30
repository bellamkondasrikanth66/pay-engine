package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.reconciliation.source.LedgerIntegrity;

import static com.payengine.reconciliation.verification.PaymentRules.describe;
import static com.payengine.reconciliation.verification.PaymentRules.money;

/** Judges ledger transactions that no payment knows, and the ledger as a whole. */
final class LedgerRules {

    private LedgerRules() {
    }

    /**
     * Deposits bring money into the system and never have a payment. A transfer or a reversal
     * without one is unexplained, even if both cancel each other out. That only makes it less
     * severe, and lets an operator acknowledge it.
     *
     * @param related the transaction itself, what it reverses and what reverses it
     */
    static Comparison judgeUnclaimed(LedgerSnapshot transaction, List<LedgerSnapshot> related) {
        return Comparison.of(Outcome.EXPECTED, switch (transaction.type()) {
            case DEPOSIT -> List.of();
            case TRANSFER -> List.of(unexplained(DiscrepancyType.UNMATCHED_LEDGER_TRANSFER, transaction, transaction,
                    related, "A payment that knows this transfer"));
            case REVERSAL -> List.of(unexplained(DiscrepancyType.UNEXPECTED_REVERSAL, transaction,
                    related.stream().filter(other -> other.id().equals(transaction.reversalOf())).findFirst()
                            .orElse(null), related, "A refund that knows this reversal"));
        });
    }

    private static Discrepancy unexplained(DiscrepancyType type, LedgerSnapshot transaction, LedgerSnapshot transfer,
            List<LedgerSnapshot> related, String expected) {
        List<LedgerSnapshot> reversals = transfer == null ? List.of() : related.stream()
                .filter(other -> transfer.id().equals(other.reversalOf())).toList();
        boolean reversedExactly = reversals.size() == 1 && transfer.type() == TransactionType.TRANSFER
                && reversals.getFirst().undoes(transfer);
        String observed = describe(transaction) + ", which no payment knows"
                + (!reversedExactly ? ""
                : transaction == transfer ? "; exactly reversed by " + reversals.getFirst().id()
                : "; it returned the transfer exactly");
        return new Discrepancy(type, transaction.id(), reversedExactly ? Severity.LOW : type.severity(), null, null,
                null, transaction.id(), expected, observed, transaction.amount(), transaction.currency(),
                transaction.reversalOf() == null ? transaction.id() : transaction.reversalOf(), reversedExactly,
                transaction.createdAt());
    }

    /** The ledger answers for one moment, so none of this can be normal delay. */
    static List<Discrepancy> judge(LedgerIntegrity integrity) {
        List<Discrepancy> found = new ArrayList<>();
        integrity.balanceDiscrepancies().forEach(item -> found.add(internal(
                DiscrepancyType.BALANCE_PROJECTION_MISMATCH, item.ledgerAccountId(), null,
                "Balance of " + item.journalBalance().toPlainString() + ", the sum of the journal entries",
                item.recordedBalance() == null ? "No stored balance"
                        : "Stored balance of " + item.recordedBalance().toPlainString(),
                item.journalBalance().subtract(
                        item.recordedBalance() == null ? BigDecimal.ZERO : item.recordedBalance()),
                integrity.currency())));
        integrity.unbalancedTransactions().forEach(item -> found.add(internal(
                DiscrepancyType.UNBALANCED_JOURNAL, item.transactionId(), item.transactionId(),
                "Equal debits and credits", "Debits of " + item.debits().toPlainString() + " and credits of "
                        + item.credits().toPlainString(),
                item.debits().subtract(item.credits()), integrity.currency())));
        integrity.negativeBalances().forEach(item -> found.add(internal(
                DiscrepancyType.NEGATIVE_CUSTOMER_BALANCE, item.ledgerAccountId(), null,
                "A balance of at least 0.00", "Balance of " + item.balance().toPlainString(), item.balance(),
                integrity.currency())));
        if (integrity.systemFunding().compareTo(integrity.customerLiabilities()) != 0) {
            found.add(internal(DiscrepancyType.FUNDING_MISMATCH, Subject.LEDGER.id(), null,
                    "Customer balances of " + money(integrity.systemFunding(), integrity.currency())
                            + ", as much as was ever deposited",
                    "Customer balances of " + money(integrity.customerLiabilities(), integrity.currency()),
                    integrity.systemFunding().subtract(integrity.customerLiabilities()), integrity.currency()));
        }
        return found;
    }

    private static Discrepancy internal(DiscrepancyType type, UUID item, UUID transaction, String expected,
            String observed, BigDecimal difference, String currency) {
        return new Discrepancy(type, item, type.severity(), null, null, null, transaction, expected, observed,
                difference.abs(), currency, item, false, Instant.EPOCH);
    }
}
