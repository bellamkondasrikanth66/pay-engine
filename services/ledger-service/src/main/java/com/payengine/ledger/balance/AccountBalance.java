package com.payengine.ledger.balance;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.journal.EntryType;
import com.payengine.ledger.money.Currency;
import com.payengine.ledger.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * The current total of an account's entries. It exists so that funds can be checked and
 * locked quickly; the journal remains the authoritative record.
 */
@Entity
@Table(name = "account_balances")
public class AccountBalance {

    @Id
    private UUID ledgerAccountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private Money balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Currency currency;

    @Version
    private Long version;

    @Column(nullable = false)
    private Instant updatedAt;

    protected AccountBalance() {
    }

    public AccountBalance(LedgerAccount account) {
        this.ledgerAccountId = account.getId();
        this.balance = Money.ZERO;
        this.currency = account.getCurrency();
        this.updatedAt = account.getCreatedAt();
    }

    /**
     * Applies one entry. Only the posting engine may call this, with the row locked and in
     * the same transaction that records the entry.
     */
    public void apply(EntryType entryType, EntryType normalBalance, Money amount) {
        this.balance = entryType == normalBalance ? balance.plus(amount) : balance.minus(amount);
        this.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getLedgerAccountId() {
        return ledgerAccountId;
    }

    public Money getBalance() {
        return balance;
    }

    public Currency getCurrency() {
        return currency;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
