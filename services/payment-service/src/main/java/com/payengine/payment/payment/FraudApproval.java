package com.payengine.payment.payment;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** The operator's approval that a held payment currently relies on. */
@Embeddable
record FraudApproval(
        @Column(name = "fraud_approval_id") UUID approvalId,
        @Column(name = "fraud_approval_expires_at") Instant expiresAt) {
}
