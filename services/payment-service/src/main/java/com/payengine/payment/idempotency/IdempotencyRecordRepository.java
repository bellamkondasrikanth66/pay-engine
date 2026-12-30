package com.payengine.payment.idempotency;

import java.util.Optional;
import java.util.UUID;

import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, String> {

    /** The resource that an identical earlier request created. A different request is refused. */
    default Optional<UUID> findResource(IdempotencyKey key, String fingerprint) {
        return findById(key.value()).map(record -> {
            if (!record.getRequestFingerprint().equals(fingerprint)) {
                throw new PaymentException(ErrorCode.IDEMPOTENCY_CONFLICT,
                        "This idempotency key was already used for a different request.");
            }
            return record.getResourceId();
        });
    }
}
