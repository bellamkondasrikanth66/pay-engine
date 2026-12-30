package com.payengine.reconciliation.projection;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A ledger transaction. Posted transactions never change, so every copy is current.
 *
 * @param debitedAccountId null for a system account, like the credited one
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LedgerSnapshot(
        UUID id,
        UUID referenceId,
        TransactionType type,
        BigDecimal amount,
        String currency,
        UUID reversalOf,
        UUID debitedAccountId,
        UUID creditedAccountId,
        Instant createdAt) {

    /** Whether this returns exactly what the other transaction moved. */
    public boolean undoes(LedgerSnapshot original) {
        return original.id().equals(reversalOf)
                && amount.compareTo(original.amount()) == 0
                && currency.equals(original.currency())
                && debitedAccountId != null && debitedAccountId.equals(original.creditedAccountId())
                && creditedAccountId != null && creditedAccountId.equals(original.debitedAccountId());
    }
}
