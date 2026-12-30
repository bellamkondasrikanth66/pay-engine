package com.payengine.payment.refund;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

public record RefundResponse(
        UUID id,
        @Schema(example = "REF-2N8V4HT6WXYZ") String refundReference,
        UUID paymentId,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        String reason,
        RefundStatus status,
        @Schema(description = "Why the refund was rejected, failed or needs review; otherwise null")
        String failureCode,
        String failureReason,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt) {

    static RefundResponse from(Refund refund) {
        return new RefundResponse(
                refund.getId(),
                refund.getReference(),
                refund.getPaymentId(),
                refund.getAmount().amount(),
                refund.getCurrency(),
                refund.getReason(),
                refund.getStatus(),
                refund.getFailureCode(),
                refund.getFailureReason(),
                refund.getCreatedAt(),
                refund.getUpdatedAt(),
                refund.getCompletedAt());
    }
}
