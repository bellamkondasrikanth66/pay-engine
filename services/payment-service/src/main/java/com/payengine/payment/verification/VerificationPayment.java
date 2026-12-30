package com.payengine.payment.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.money.Currency;
import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.refund.RefundStatus;
import io.swagger.v3.oas.annotations.media.Schema;

/** What another service needs to compare a payment with the ledger. It contains no free text. */
record VerificationPayment(
        UUID id,
        String paymentReference,
        UUID sourceAccountId,
        UUID destinationAccountId,
        @Schema(example = "200.00") BigDecimal amount,
        Currency currency,
        PaymentStatus status,
        @Schema(description = "The reference that the transfer has in the ledger, if there is one")
        UUID ledgerReferenceId,
        @Schema(description = "The confirmed transfer; kept after a refund") UUID ledgerTransactionId,
        @Schema(description = "Sequence number of the payment's latest event; 0 if it has none. A higher number is "
                + "newer") long eventSequence,
        Instant createdAt,
        @Schema(description = "Latest change of the payment or one of its refunds") Instant updatedAt,
        @Schema(description = "Oldest first, including refunds that were rejected") List<Refund> refunds) {

    record Refund(
            UUID id,
            String refundReference,
            RefundStatus status,
            BigDecimal amount,
            Currency currency,
            UUID ledgerReferenceId,
            UUID originalLedgerTransactionId,
            @Schema(description = "The confirmed reversal") UUID ledgerReversalId) {
    }
}
