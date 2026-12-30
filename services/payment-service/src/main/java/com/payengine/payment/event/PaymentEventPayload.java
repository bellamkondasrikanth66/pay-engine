package com.payengine.payment.event;

import java.util.UUID;

/**
 * The published part of a payment or refund. The customer's own texts are left out, because
 * they might contain personal data.
 *
 * @param refundId only for refund events, like the refund reference
 * @param amount a decimal string, so that no JSON reader can round it
 * @param reasonCode why the payment or refund was not successful
 * @param ledgerReferenceId the reference that the transfer or reversal has in the ledger, if there is one
 * @param ledgerTransactionId the confirmed transfer or reversal
 */
record PaymentEventPayload(
        UUID paymentId,
        String paymentReference,
        UUID refundId,
        String refundReference,
        UUID sourceAccountId,
        UUID destinationAccountId,
        String amount,
        String currency,
        String reasonCode,
        UUID ledgerReferenceId,
        UUID ledgerTransactionId) {
}
