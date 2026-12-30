package com.payengine.ledger.journal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

public record AccountEntryResponse(
        UUID id,
        UUID transactionId,
        UUID referenceId,
        TransactionType transactionType,
        @Schema(description = "For a customer account, a credit adds money and a debit removes it")
        EntryType entryType,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        String description,
        Instant createdAt) {

    static AccountEntryResponse from(LedgerEntry entry) {
        JournalTransaction transaction = entry.getTransaction();
        return new AccountEntryResponse(
                entry.getId(),
                transaction.getId(),
                transaction.getExternalReferenceId(),
                transaction.getTransactionType(),
                entry.getEntryType(),
                entry.getAmount().amount(),
                entry.getCurrency(),
                transaction.getDescription(),
                entry.getCreatedAt());
    }
}
