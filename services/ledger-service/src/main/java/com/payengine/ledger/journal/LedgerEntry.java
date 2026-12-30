package com.payengine.ledger.journal;

import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.money.Currency;
import com.payengine.ledger.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    private UUID id;

    /** Assigned by the database. */
    @Column(insertable = false, updatable = false)
    private Long entryNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "journal_transaction_id")
    private JournalTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ledger_account_id")
    private LedgerAccount account;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EntryType entryType;

    @Column(nullable = false, precision = 19, scale = 2)
    private Money amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Currency currency;

    @Column(nullable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    /** The amount, currency and time always come from the transaction. */
    public LedgerEntry(JournalTransaction transaction, LedgerAccount account, EntryType entryType) {
        this.id = UUID.randomUUID();
        this.transaction = transaction;
        this.account = account;
        this.entryType = entryType;
        this.amount = transaction.getAmount();
        this.currency = transaction.getCurrency();
        this.createdAt = transaction.getCreatedAt();
    }

    public UUID getId() {
        return id;
    }

    public JournalTransaction getTransaction() {
        return transaction;
    }

    public LedgerAccount getAccount() {
        return account;
    }

    public EntryType getEntryType() {
        return entryType;
    }

    public Money getAmount() {
        return amount;
    }

    public Currency getCurrency() {
        return currency;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
