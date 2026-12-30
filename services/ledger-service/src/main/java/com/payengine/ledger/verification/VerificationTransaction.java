package com.payengine.ledger.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.journal.TransactionType;
import com.payengine.ledger.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

/** What another service needs to compare a posting with its own records. It contains no free text. */
record VerificationTransaction(
        UUID id,
        UUID referenceId,
        TransactionType type,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        @Schema(description = "The transaction this one reverses") UUID reversalOf,
        @Schema(description = "Customer account that was debited; null for a system account") UUID debitedAccountId,
        @Schema(description = "Customer account that was credited; null for a system account") UUID creditedAccountId,
        Instant createdAt) {
}
