package com.payengine.payment.refund;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    /** The workflow also needs the payment, after the transaction has ended. */
    @Override
    @EntityGraph(attributePaths = "payment")
    Optional<Refund> findById(UUID id);

    @Query("SELECT refund.payment.id FROM Refund refund WHERE refund.id = :id")
    Optional<UUID> findPaymentId(UUID id);

    /** At most one for each payment. */
    @Query("SELECT refund FROM Refund refund JOIN FETCH refund.payment payment WHERE payment.id IN :paymentIds "
            + "AND refund.status = MANUAL_REVIEW")
    List<Refund> findUnderReview(Collection<UUID> paymentIds);

    @Query("SELECT refund FROM Refund refund JOIN FETCH refund.payment payment WHERE payment.id = :paymentId "
            + "ORDER BY refund.createdAt DESC, refund.id")
    List<Refund> findByPayment(UUID paymentId);
}
