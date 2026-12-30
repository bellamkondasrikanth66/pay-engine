package com.payengine.ledger.idempotency;

import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.journal.TransactionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The outcome of a committed request. Rejected and failed requests leave no record. */
@Entity
@Immutable
@Table(name = "idempotency_records")
public class IdempotencyRecord {

    @Id
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionType operationType;

    @Column(nullable = false)
    private String requestFingerprint;

    @Column(nullable = false)
    private UUID journalTransactionId;

    /** The response as JSON. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String recordedResult;

    @Column(nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(IdempotencyKey key, TransactionType operationType, String requestFingerprint,
            UUID journalTransactionId, String recordedResult, Instant createdAt) {
        this.idempotencyKey = key.value();
        this.operationType = operationType;
        this.requestFingerprint = requestFingerprint;
        this.journalTransactionId = journalTransactionId;
        this.recordedResult = recordedResult;
        this.createdAt = createdAt;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public String getRecordedResult() {
        return recordedResult;
    }
}
