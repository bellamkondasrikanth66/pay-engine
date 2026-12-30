package com.payengine.reconciliation.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.projection.TransactionType;

/** A payment and the ledger transactions that it should or should not have. */
public final class TestPayment {

    public final UUID id = UUID.randomUUID();

    public final UUID source = UUID.randomUUID();

    public final UUID destination = UUID.randomUUID();

    public final UUID ledgerReference = UUID.randomUUID();

    private final BigDecimal amount;

    private final Instant createdAt;

    private final List<RefundSnapshot> refunds = new ArrayList<>();

    private PaymentStatus status;

    private UUID ledgerTransaction;

    private long sequence = 1;

    private Instant updatedAt;

    private TestPayment(String amount, PaymentStatus status, Instant createdAt) {
        this.amount = new BigDecimal(amount);
        this.status = status;
        this.createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
    }

    public static TestPayment of(String amount, PaymentStatus status, Instant createdAt) {
        return new TestPayment(amount, status, createdAt);
    }

    /** A payment that knows its transfer, whether or not the ledger has it. */
    public static TestPayment completed(String amount, Instant createdAt) {
        return of(amount, PaymentStatus.INITIATED, createdAt).completedAs(UUID.randomUUID());
    }

    public TestPayment completedAs(UUID transaction) {
        ledgerTransaction = transaction;
        return change(PaymentStatus.COMPLETED, updatedAt);
    }

    public TestPayment change(PaymentStatus newStatus, Instant time) {
        status = newStatus;
        sequence++;
        updatedAt = time.truncatedTo(ChronoUnit.MICROS);
        return this;
    }

    /** Adds a refund. A completed one knows its reversal, whether or not the ledger has it. */
    public RefundSnapshot refund(RefundStatus refundStatus) {
        RefundSnapshot refund = new RefundSnapshot(UUID.randomUUID(), "REF-" + UUID.randomUUID(), refundStatus,
                amount, "USD", UUID.randomUUID(), ledgerTransaction,
                refundStatus == RefundStatus.COMPLETED ? UUID.randomUUID() : null);
        refunds.add(refund);
        change(refundStatus == RefundStatus.COMPLETED ? PaymentStatus.REFUNDED
                : refundStatus.isOpen() ? PaymentStatus.REFUND_PENDING : PaymentStatus.COMPLETED, updatedAt);
        return refund;
    }

    public PaymentSnapshot snapshot() {
        return new PaymentSnapshot(id, reference(), source, destination, amount, "USD", status, ledgerReference,
                ledgerTransaction, sequence, createdAt, updatedAt, refunds);
    }

    public String reference() {
        return "PAY-" + id;
    }

    /** Exactly the transfer that this payment should have. */
    public LedgerSnapshot transfer() {
        return posting(ledgerTransaction == null ? UUID.randomUUID() : ledgerTransaction, "USD",
                amount.toPlainString(), source, destination);
    }

    public LedgerSnapshot posting(UUID transactionId, String currency, String postedAmount, UUID from, UUID to) {
        return new LedgerSnapshot(transactionId, ledgerReference, TransactionType.TRANSFER,
                new BigDecimal(postedAmount), currency, null, from, to, createdAt);
    }

    /** Exactly the reversal that a refund of this payment should have. */
    public LedgerSnapshot reversal(RefundSnapshot refund) {
        return reversal(transfer(), refund.ledgerReversalId() == null ? UUID.randomUUID() : refund.ledgerReversalId(),
                refund.ledgerReferenceId(), amount.toPlainString());
    }

    public static LedgerSnapshot reversal(LedgerSnapshot original, UUID transactionId, UUID reference,
            String amount) {
        return new LedgerSnapshot(transactionId, reference, TransactionType.REVERSAL, new BigDecimal(amount),
                original.currency(), original.id(), original.creditedAccountId(), original.debitedAccountId(),
                original.createdAt());
    }

    /** A reversal that nobody asked for. */
    public static LedgerSnapshot reversal(LedgerSnapshot original) {
        return reversal(original, UUID.randomUUID(), UUID.randomUUID(), original.amount().toPlainString());
    }

    /** A transfer that no payment knows. */
    public static LedgerSnapshot unknownTransfer(String amount, Instant postedAt) {
        return new LedgerSnapshot(UUID.randomUUID(), UUID.randomUUID(), TransactionType.TRANSFER,
                new BigDecimal(amount), "USD", null, UUID.randomUUID(), UUID.randomUUID(),
                postedAt.truncatedTo(ChronoUnit.MICROS));
    }

    public static LedgerSnapshot deposit(String amount, Instant postedAt) {
        return new LedgerSnapshot(UUID.randomUUID(), UUID.randomUUID(), TransactionType.DEPOSIT,
                new BigDecimal(amount), "USD", null, null, UUID.randomUUID(),
                postedAt.truncatedTo(ChronoUnit.MICROS));
    }
}
