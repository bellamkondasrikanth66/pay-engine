package com.payengine.ledger.journal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A posted transaction. This is also stored as the result of an idempotent request, so
 * fields may be added but not renamed or removed.
 */
public record TransactionResponse(
        UUID id,
        UUID referenceId,
        TransactionType type,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        String description,
        @Schema(description = "The transaction this one reverses") UUID reversalOf,
        Instant createdAt,
        List<Entry> entries) {

    public record Entry(
            @Schema(description = "Customer account; absent for a system account") UUID accountId,
            @Schema(description = "System account; absent for a customer account") String accountCode,
            EntryType entryType,
            @Schema(example = "200.00") BigDecimal amount) {
    }

    /** Describes a transaction by the account it debits and the account it credits. */
    public static TransactionResponse of(JournalTransaction transaction, LedgerAccount debited,
            LedgerAccount credited) {
        return of(transaction, List.of(
                entry(transaction, debited, EntryType.DEBIT),
                entry(transaction, credited, EntryType.CREDIT)));
    }

    static TransactionResponse fromEntries(JournalTransaction transaction, List<LedgerEntry> entries) {
        return of(transaction, entries.stream()
                .map(entry -> entry(transaction, entry.getAccount(), entry.getEntryType()))
                .toList());
    }

    private static TransactionResponse of(JournalTransaction transaction, List<Entry> entries) {
        return new TransactionResponse(
                transaction.getId(),
                transaction.getExternalReferenceId(),
                transaction.getTransactionType(),
                transaction.getAmount().amount(),
                transaction.getCurrency(),
                transaction.getDescription(),
                transaction.getReversalOf(),
                transaction.getCreatedAt(),
                entries);
    }

    private static Entry entry(JournalTransaction transaction, LedgerAccount account, EntryType entryType) {
        return new Entry(account.getExternalAccountId(), account.getAccountCode(), entryType,
                transaction.getAmount().amount());
    }
}
