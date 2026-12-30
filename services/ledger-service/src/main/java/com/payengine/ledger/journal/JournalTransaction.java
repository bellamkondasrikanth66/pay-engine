package com.payengine.ledger.journal;

import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.money.Currency;
import com.payengine.ledger.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** One financial event. Its entries hold the individual debits and credits. */
@Entity
@Immutable
@Table(name = "journal_transactions")
public class JournalTransaction {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID externalReferenceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionType transactionType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Currency currency;

    @Column(nullable = false, precision = 19, scale = 2)
    private Money amount;

    private String description;

    private UUID reversalOf;

    @Column(nullable = false)
    private Instant createdAt;

    protected JournalTransaction() {
    }

    public JournalTransaction(UUID id, UUID externalReferenceId, TransactionType transactionType, Money amount,
            String description, UUID reversalOf, Instant createdAt) {
        this.id = id;
        this.externalReferenceId = externalReferenceId;
        this.transactionType = transactionType;
        this.currency = Currency.USD;
        this.amount = amount;
        this.description = description;
        this.reversalOf = reversalOf;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getExternalReferenceId() {
        return externalReferenceId;
    }

    public TransactionType getTransactionType() {
        return transactionType;
    }

    public Currency getCurrency() {
        return currency;
    }

    public Money getAmount() {
        return amount;
    }

    public String getDescription() {
        return description;
    }

    public UUID getReversalOf() {
        return reversalOf;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
