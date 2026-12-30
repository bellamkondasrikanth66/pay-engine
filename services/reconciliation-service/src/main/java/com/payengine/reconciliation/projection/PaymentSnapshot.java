package com.payengine.reconciliation.projection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.payengine.reconciliation.projection.PaymentStatus.Expectation;

/**
 * A payment as the payment service described it at one moment.
 *
 * @param ledgerReferenceId null if only events from before this field was introduced have arrived
 * @param eventSequence with {@code updatedAt}, tells which of two snapshots is newer
 * @param createdAt null if it is not known yet
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentSnapshot(
        UUID id,
        String paymentReference,
        UUID sourceAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        UUID ledgerReferenceId,
        UUID ledgerTransactionId,
        long eventSequence,
        Instant createdAt,
        Instant updatedAt,
        List<RefundSnapshot> refunds) {

    public PaymentSnapshot {
        refunds = refunds == null ? List.of() : List.copyOf(refunds);
    }

    /** Whether everything is known that identifies its transactions in the ledger. */
    public boolean isIdentifiable() {
        return ledgerReferenceId != null && refunds.stream().allMatch(refund -> refund.ledgerReferenceId() != null);
    }

    /** The references under which it and its refunds may appear in the ledger. */
    public List<UUID> ledgerReferences() {
        return Stream.concat(Stream.ofNullable(ledgerReferenceId), refunds.stream().map(RefundSnapshot::ledgerReferenceId))
                .filter(Objects::nonNull).toList();
    }

    /** The ledger transactions that it and its refunds recorded. */
    public List<UUID> ledgerTransactions() {
        return Stream.concat(Stream.ofNullable(ledgerTransactionId), refunds.stream().map(RefundSnapshot::ledgerReversalId))
                .filter(Objects::nonNull).toList();
    }

    /** While only a refund is in question, the transfer itself is certain. */
    public Expectation expectation() {
        return status == PaymentStatus.MANUAL_REVIEW && ledgerTransactionId != null ? Expectation.TRANSFER
                : status.expectation();
    }
}
