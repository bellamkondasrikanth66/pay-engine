package com.payengine.ledger.posting;

import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.journal.TransactionType;
import com.payengine.ledger.money.Money;

/**
 * A validated instruction to move one amount from the debited to the credited account.
 * With a single amount for both sides, an unbalanced posting cannot be expressed.
 */
record Posting(
        PostingIdentity identity,
        TransactionType type,
        Money amount,
        String description,
        LedgerAccount debited,
        LedgerAccount credited,
        UUID reversalOf) {

    /** What makes a posting unique: the caller's key and reference, and what was asked for. */
    record PostingIdentity(IdempotencyKey key, String fingerprint, UUID referenceId) {
    }
}
