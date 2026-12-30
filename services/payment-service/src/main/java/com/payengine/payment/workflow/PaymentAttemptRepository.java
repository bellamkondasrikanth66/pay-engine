package com.payengine.payment.workflow;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, Long> {

    int countByPaymentId(UUID paymentId);
}
