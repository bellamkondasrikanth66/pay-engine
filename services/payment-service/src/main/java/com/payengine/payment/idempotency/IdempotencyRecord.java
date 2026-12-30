package com.payengine.payment.idempotency;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Immutable;

import org.springframework.data.domain.Persistable;

/**
 * Connects a client's key to the resource its first request created. It is committed
 * together with that resource and before any other service is called.
 *
 * <p>Saving must always insert. Without {@link Persistable}, Spring Data would first look for
 * the key and, if another request had just committed it, keep that record without an error.
 * The unique constraint would then not stop the second payment.
 */
@Entity
@Immutable
@Table(name = "payment_idempotency")
public class IdempotencyRecord implements Persistable<String> {

    public static final String UNIQUE_KEY = "pk_payment_idempotency";

    @Id
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClientOperation operationType;

    @Column(nullable = false)
    private String requestFingerprint;

    private UUID paymentId;

    private UUID refundId;

    @Column(nullable = false)
    private Instant createdAt;

    @Transient
    private boolean stored;

    protected IdempotencyRecord() {
    }

    private IdempotencyRecord(IdempotencyKey key, ClientOperation operationType, String requestFingerprint,
            UUID paymentId, UUID refundId, Instant createdAt) {
        this.idempotencyKey = key.value();
        this.operationType = operationType;
        this.requestFingerprint = requestFingerprint;
        this.paymentId = paymentId;
        this.refundId = refundId;
        this.createdAt = createdAt;
    }

    public static IdempotencyRecord forPayment(IdempotencyKey key, String fingerprint, UUID paymentId, Instant now) {
        return new IdempotencyRecord(key, ClientOperation.PAYMENT, fingerprint, paymentId, null, now);
    }

    public static IdempotencyRecord forRefund(IdempotencyKey key, String fingerprint, UUID refundId, Instant now) {
        return new IdempotencyRecord(key, ClientOperation.REFUND, fingerprint, null, refundId, now);
    }

    @PostLoad
    void markAsStored() {
        stored = true;
    }

    @Override
    public String getId() {
        return idempotencyKey;
    }

    @Override
    public boolean isNew() {
        return !stored;
    }

    String getRequestFingerprint() {
        return requestFingerprint;
    }

    UUID getResourceId() {
        return operationType == ClientOperation.PAYMENT ? paymentId : refundId;
    }
}
