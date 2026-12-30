package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

public record PaymentResponse(
        UUID id,
        @Schema(example = "PAY-7K3M9QX2ABCD") String paymentReference,
        UUID sourceAccountId,
        UUID destinationAccountId,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        String description,
        PaymentStatus status,
        @Schema(description = "Why the payment was rejected, failed or is under review; otherwise null",
                example = "INSUFFICIENT_FUNDS") String failureCode,
        String failureReason,
        Instant createdAt,
        Instant updatedAt,
        @Schema(description = "When the ledger's confirmation of the transfer was recorded; kept after a refund")
        Instant completedAt) {

    static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getReference(),
                payment.getSourceAccountId(),
                payment.getDestinationAccountId(),
                payment.getAmount().amount(),
                payment.getCurrency(),
                payment.getDescription(),
                payment.getStatus(),
                payment.getFailureCode(),
                payment.getFailureReason(),
                payment.getCreatedAt(),
                payment.getUpdatedAt(),
                payment.getCompletedAt());
    }
}
