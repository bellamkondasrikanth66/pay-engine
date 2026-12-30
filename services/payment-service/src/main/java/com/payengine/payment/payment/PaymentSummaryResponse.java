package com.payengine.payment.payment;

import java.math.BigDecimal;

import com.payengine.payment.money.Currency;
import io.swagger.v3.oas.annotations.media.Schema;

/** Every payment is in exactly one of the counts, so they add up to the total. */
public record PaymentSummaryResponse(
        long totalPayments,
        @Schema(description = "Transferred and not refunded, including payments with a refund in progress")
        long completedPayments,
        @Schema(description = "Transferred and refunded in full") long refundedPayments,
        @Schema(description = "Refused by a business rule") long rejectedPayments,
        @Schema(description = "Ended by a technical problem, with no money moved") long failedPayments,
        @Schema(description = "Not finished yet") long pendingPayments,
        @Schema(description = "Outcome could not be established automatically") long manualReviewPayments,
        @Schema(description = "Held before any money moved, because of the fraud screening") long fraudReviewPayments,
        @Schema(description = "Sum of all confirmed transfers, including those refunded later", example = "700.00")
        BigDecimal totalProcessedAmount,
        @Schema(description = "Sum of all confirmed refunds", example = "200.00") BigDecimal totalRefundedAmount,
        @Schema(description = "Processed minus refunded", example = "500.00") BigDecimal netProcessedAmount,
        Currency currency,
        @Schema(description = "Percentage of finished payments whose transfer was confirmed, whether or not it was "
                + "refunded later. Null if no payment has finished", example = "87.50") BigDecimal successRate) {
}
