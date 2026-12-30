package com.payengine.payment.review;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface OperatorActionRepository extends JpaRepository<OperatorAction, UUID> {

    List<OperatorAction> findByPaymentIdOrderByRecordedOrder(UUID paymentId);
}
