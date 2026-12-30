package com.payengine.payment.refund;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RefundRepository extends JpaRepository<Refund, UUID> {

    /** The workflow also needs the payment, after the transaction has ended. */
    @Override
    @EntityGraph(attributePaths = "payment")
    Optional<Refund> findById(UUID id);

    @Query("SELECT refund FROM Refund refund JOIN FETCH refund.payment payment WHERE payment.id = :paymentId "
            + "ORDER BY refund.createdAt DESC, refund.id")
    List<Refund> findByPayment(UUID paymentId);
}
