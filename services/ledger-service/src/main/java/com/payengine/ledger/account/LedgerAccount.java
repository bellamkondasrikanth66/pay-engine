package com.payengine.ledger.account;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.payengine.ledger.journal.EntryType;
import com.payengine.ledger.money.Currency;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "ledger_accounts")
public class LedgerAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID externalAccountId;

    private String accountCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LedgerAccountType accountType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EntryType normalBalance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Currency currency;

    @Column(nullable = false)
    private Instant createdAt;

    protected LedgerAccount() {
    }

    /** Creates a customer wallet. The funding account is created by a database migration. */
    public LedgerAccount(UUID externalAccountId) {
        this.externalAccountId = externalAccountId;
        this.accountType = LedgerAccountType.CUSTOMER_WALLET;
        this.normalBalance = accountType.normalBalance();
        this.currency = Currency.USD;
        this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() {
        return id;
    }

    public UUID getExternalAccountId() {
        return externalAccountId;
    }

    public String getAccountCode() {
        return accountCode;
    }

    public EntryType getNormalBalance() {
        return normalBalance;
    }

    public Currency getCurrency() {
        return currency;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
