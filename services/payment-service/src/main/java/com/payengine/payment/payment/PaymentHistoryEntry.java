package com.payengine.payment.payment;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

public record PaymentHistoryEntry(
        @Schema(description = "Null for the first entry") PaymentStatus previousStatus,
        PaymentStatus newStatus,
        @Schema(description = "Null for ordinary progress") String reasonCode,
        String description,
        String correlationId,
        Instant occurredAt) {

    static PaymentHistoryEntry from(PaymentStatusChange change) {
        return new PaymentHistoryEntry(change.getPreviousStatus(), change.getNewStatus(), change.getReasonCode(),
                change.getDescription(), change.getCorrelationId(), change.getOccurredAt());
    }
}
