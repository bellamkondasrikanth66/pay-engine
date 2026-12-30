package com.payengine.reconciliation.projection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

    /** While only a refund is in question, the transfer itself is certain. */
    public Expectation expectation() {
        return status == PaymentStatus.MANUAL_REVIEW && ledgerTransactionId != null ? Expectation.TRANSFER
                : status.expectation();
    }

    public boolean isSameVersionAs(PaymentSnapshot other) {
        return eventSequence == other.eventSequence && updatedAt.equals(other.updatedAt);
    }
}
