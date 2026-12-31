package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The payments that were created in one interval, in their current state. The sums over all
 * intervals are the numbers of {@link PaymentSummaryResponse} for the same period.
 */
record PaymentTimelineEntry(
        @Schema(description = "When the interval begins") Instant start,
        long totalPayments,
        @Schema(description = "Held by the fraud screening or waiting for a person to establish the outcome")
        long reviewPayments,
        @Schema(description = "Sum of all confirmed transfers, including those refunded later", example = "700.00")
        BigDecimal processedAmount,
        @Schema(description = "Sum of all confirmed refunds", example = "200.00") BigDecimal refundedAmount,
        @Schema(description = "Processed minus refunded", example = "500.00") BigDecimal netAmount) {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    static PaymentTimelineEntry empty(Instant start) {
        return new PaymentTimelineEntry(start, 0, 0, ZERO, ZERO, ZERO);
    }
}
