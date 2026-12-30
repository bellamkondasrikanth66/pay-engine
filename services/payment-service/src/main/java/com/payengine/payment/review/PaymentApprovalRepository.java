package com.payengine.payment.review;

import java.util.List;
import java.util.UUID;

import com.payengine.payment.payment.PaymentApproval;

import org.springframework.data.jpa.repository.JpaRepository;

interface PaymentApprovalRepository extends JpaRepository<PaymentApproval, UUID> {

    List<PaymentApproval> findByPaymentIdOrderByApprovedAt(UUID paymentId);
}
