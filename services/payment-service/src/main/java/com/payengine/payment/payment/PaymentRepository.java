package com.payengine.payment.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    /** Makes simultaneous refund requests for one payment take turns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT payment FROM Payment payment WHERE payment.id = :id")
    Optional<Payment> findAndLock(UUID id);

    @Query("SELECT change FROM PaymentStatusChange change WHERE change.payment.id = :id ORDER BY change.id")
    List<PaymentStatusChange> findHistory(UUID id);
}
