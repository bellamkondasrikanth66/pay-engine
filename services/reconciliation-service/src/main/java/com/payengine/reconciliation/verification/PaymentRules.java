package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.PaymentStatus.Expectation;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.projection.TransactionType;

/**
 * Compares one payment and its refunds with the ledger. Transactions belong to a payment only
 * through references and IDs. Equal amounts or times never connect anything.
 */
final class PaymentRules {

    private final PaymentSnapshot payment;

    private final List<LedgerSnapshot> postings;

    private final List<Discrepancy> found = new ArrayList<>();

    private PaymentRules(PaymentSnapshot payment, List<LedgerSnapshot> postings) {
        this.payment = payment;
        this.postings = postings;
    }

    /** @param postings everything the ledger has for the payment's references and transactions */
    static Comparison compare(PaymentSnapshot payment, List<LedgerSnapshot> postings) {
        return new PaymentRules(payment, postings).compare();
    }

    private Comparison compare() {
        List<LedgerSnapshot> transfers = postings.stream()
                .filter(posting -> posting.id().equals(payment.ledgerTransactionId())
                        || posting.referenceId().equals(payment.ledgerReferenceId()))
                .toList();
        LedgerSnapshot transfer = transfers.stream()
                .filter(posting -> payment.ledgerTransactionId() == null
                        || posting.id().equals(payment.ledgerTransactionId()))
                .findFirst().orElse(null);
        switch (payment.expectation()) {
            case TRANSFER -> compareTransfer(transfer, transfers);
            case NO_TRANSFER -> transfers.forEach(posting -> add(DiscrepancyType.UNEXPECTED_LEDGER_POSTING,
                    posting, "No transaction, because the payment is " + payment.status(), latest(posting)));
            case HELD -> transfers.forEach(posting -> add(DiscrepancyType.HELD_PAYMENT_WITH_POSTING,
                    posting, "No transaction while the payment is held", latest(posting)));
            case OPEN -> transfers.forEach(posting -> {
                // Retries change the payment again and again, so only the posting's age counts.
                add(DiscrepancyType.PENDING_PAYMENT_WITH_POSTING, posting,
                        "The payment takes over the transaction soon after it was posted; it is "
                                + payment.status(), posting.createdAt());
                compareDetails(posting);
            });
        }
        compareRefunds(transfer, transfers);
        return Comparison.of(outcomeIfConsistent(), found);
    }

    private Outcome outcomeIfConsistent() {
        if (payment.expectation() == Expectation.OPEN
                || payment.refunds().stream().anyMatch(refund -> refund.status().isOpen())) {
            return Outcome.PENDING;
        }
        return payment.expectation() == Expectation.TRANSFER ? Outcome.MATCHED : Outcome.EXPECTED;
    }

    private void compareTransfer(LedgerSnapshot transfer, List<LedgerSnapshot> transfers) {
        if (transfer == null) {
            found.add(discrepancy(DiscrepancyType.MISSING_LEDGER_POSTING, payment.id(), null,
                    payment.ledgerTransactionId(),
                    "Transfer of " + money(payment.amount(), payment.currency()) + ", recorded by the payment as "
                            + payment.ledgerTransactionId(),
                    transfers.isEmpty() ? "No transaction for this payment"
                            : "Another transaction for this payment: " + transfers.getFirst().id(),
                    payment.amount(), payment.updatedAt()));
            return;
        }
        transfers.stream().filter(posting -> posting != transfer).forEach(posting -> add(
                DiscrepancyType.DUPLICATE_LEDGER_POSTING, posting, "Only transaction " + transfer.id(),
                latest(posting)));
        compareDetails(transfer);
    }

    private void compareDetails(LedgerSnapshot posting) {
        if (posting.amount().compareTo(payment.amount()) != 0) {
            found.add(discrepancy(DiscrepancyType.AMOUNT_MISMATCH, posting.id(), null, posting.id(),
                    payment.amount().toPlainString(), posting.amount().toPlainString(),
                    posting.amount().subtract(payment.amount()).abs(), posting.createdAt()));
        }
        if (!posting.currency().equals(payment.currency())) {
            found.add(discrepancy(DiscrepancyType.CURRENCY_MISMATCH, posting.id(), null, posting.id(),
                    payment.currency(), posting.currency(), posting.amount(), posting.createdAt()));
        }
        if (posting.type() != TransactionType.TRANSFER
                || !payment.sourceAccountId().equals(posting.debitedAccountId())
                || !payment.destinationAccountId().equals(posting.creditedAccountId())) {
            found.add(discrepancy(DiscrepancyType.ACCOUNT_MISMATCH, posting.id(), null, posting.id(),
                    movement(TransactionType.TRANSFER, payment.sourceAccountId(), payment.destinationAccountId()),
                    movement(posting.type(), posting.debitedAccountId(), posting.creditedAccountId()),
                    posting.amount(), posting.createdAt()));
        }
    }

    private void compareRefunds(LedgerSnapshot transfer, List<LedgerSnapshot> transfers) {
        Set<UUID> explained = new HashSet<>();
        for (RefundSnapshot refund : payment.refunds()) {
            LedgerSnapshot reversal = postings.stream()
                    .filter(posting -> posting.id().equals(refund.ledgerReversalId())
                            || posting.referenceId().equals(refund.ledgerReferenceId()))
                    .findFirst().orElse(null);
            if (reversal == null) {
                if (refund.status() == RefundStatus.COMPLETED) {
                    found.add(discrepancy(DiscrepancyType.MISSING_REVERSAL, refund.id(), refund.id(),
                            refund.ledgerReversalId(),
                            "Reversal of " + money(refund.amount(), refund.currency()) + ", recorded by the refund as "
                                    + refund.ledgerReversalId(),
                            "No transaction for this refund", refund.amount(), payment.updatedAt()));
                }
            }
            else if (refund.status() == RefundStatus.COMPLETED || refund.status().isOpen()) {
                explained.add(reversal.id());
                if (refund.status().isOpen()) {
                    found.add(discrepancy(DiscrepancyType.PENDING_PAYMENT_WITH_POSTING, reversal.id(), refund.id(),
                            reversal.id(), "The refund takes over the transaction soon after it was posted; it is "
                                    + refund.status(), describe(reversal), reversal.amount(), reversal.createdAt()));
                }
                compareReversal(refund, reversal, transfer);
            }
        }
        List<LedgerSnapshot> unexplained = postings.stream()
                .filter(posting -> posting.type() == TransactionType.REVERSAL && !explained.contains(posting.id()))
                .filter(posting -> transfers.stream().noneMatch(posting::equals))
                .toList();
        unexplained.forEach(posting -> add(DiscrepancyType.UNEXPECTED_REVERSAL, posting,
                "No reversal without a refund that asked for it", latest(posting)));
        if (payment.status() == PaymentStatus.REFUNDED && unexplained.isEmpty()
                && payment.refunds().stream().noneMatch(refund -> refund.status() == RefundStatus.COMPLETED)) {
            found.add(discrepancy(DiscrepancyType.MISSING_REVERSAL, payment.id(), null, null,
                    "A completed refund, because the payment is REFUNDED", "No refund and no reversal",
                    payment.amount(), payment.updatedAt()));
        }
    }

    private void compareReversal(RefundSnapshot refund, LedgerSnapshot reversal, LedgerSnapshot transfer) {
        boolean matches = transfer != null && reversal.undoes(transfer)
                && reversal.type() == TransactionType.REVERSAL
                && reversal.amount().compareTo(refund.amount()) == 0
                && reversal.currency().equals(refund.currency());
        if (!matches) {
            found.add(discrepancy(DiscrepancyType.REVERSAL_MISMATCH, refund.id(), refund.id(), reversal.id(),
                    "Reversal of transaction " + payment.ledgerTransactionId() + " with "
                            + money(refund.amount(), refund.currency()),
                    describe(reversal), reversal.amount().max(refund.amount()), reversal.createdAt()));
        }
    }

    private void add(DiscrepancyType type, LedgerSnapshot posting, String expected, Instant since) {
        found.add(discrepancy(type, posting.id(), null, posting.id(), expected, describe(posting), posting.amount(),
                since));
    }

    private Discrepancy discrepancy(DiscrepancyType type, UUID item, UUID refund, UUID transaction, String expected,
            String observed, BigDecimal amount, Instant since) {
        return new Discrepancy(type, item, type.severity(), payment.id(), payment.paymentReference(), refund,
                transaction, expected, observed, amount, payment.currency(), payment.id(), false, since);
    }

    /** The later of both changes, because the two services commit at different times. */
    private Instant latest(LedgerSnapshot posting) {
        return posting.createdAt().isAfter(payment.updatedAt()) ? posting.createdAt() : payment.updatedAt();
    }

    static String describe(LedgerSnapshot posting) {
        return posting.type() + " " + posting.id() + " of " + money(posting.amount(), posting.currency())
                + (posting.reversalOf() == null ? "" : " of transaction " + posting.reversalOf());
    }

    static String money(BigDecimal amount, String currency) {
        return amount.toPlainString() + " " + currency;
    }

    private static String movement(TransactionType type, UUID from, UUID to) {
        return type + " from " + Objects.requireNonNullElse(from, "a system account") + " to "
                + Objects.requireNonNullElse(to, "a system account");
    }
}
