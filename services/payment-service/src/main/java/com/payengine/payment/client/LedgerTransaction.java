package com.payengine.payment.client;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;

/** A transaction as the ledger service reports it. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LedgerTransaction(UUID id, UUID referenceId, String type, BigDecimal amount, String currency,
        UUID reversalOf, List<Entry> entries) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(UUID accountId, String entryType, BigDecimal amount) {
    }

    public LedgerTransaction {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }

    /** Whether this is the transfer that was asked for, and not merely one with the same reference. */
    public boolean isTransfer(UUID expectedReference, UUID source, UUID destination, Money expectedAmount,
            Currency expectedCurrency) {
        return "TRANSFER".equals(type) && reversalOf == null
                && moves(expectedReference, source, destination, expectedAmount, expectedCurrency);
    }

    /** Whether this returns the original's money from the original recipient to the sender. */
    public boolean isReversal(UUID expectedReference, UUID original, UUID recipient, UUID sender,
            Money expectedAmount, Currency expectedCurrency) {
        return "REVERSAL".equals(type) && original.equals(reversalOf)
                && moves(expectedReference, recipient, sender, expectedAmount, expectedCurrency);
    }

    private boolean moves(UUID expectedReference, UUID debited, UUID credited, Money expected,
            Currency expectedCurrency) {
        return expectedReference.equals(referenceId)
                && expectedCurrency.name().equals(currency)
                && hasAmount(amount, expected)
                && entries.size() == 2
                && hasEntry(debited, "DEBIT", expected)
                && hasEntry(credited, "CREDIT", expected);
    }

    private boolean hasEntry(UUID accountId, String entryType, Money expected) {
        return entries.stream().anyMatch(entry -> accountId.equals(entry.accountId())
                && entryType.equals(entry.entryType()) && hasAmount(entry.amount(), expected));
    }

    private static boolean hasAmount(BigDecimal actual, Money expected) {
        return actual != null && actual.compareTo(expected.amount()) == 0;
    }
}
