package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One difference between what was expected and what was found.
 *
 * @param itemId which payment, refund, transaction or account it is about. With the type and
 * the verified subject, it identifies the difference over time.
 * @param amount the money in question
 * @param rootId shared by all differences about the same money
 * @param reversedExactly whether the ledger itself has undone the transaction completely
 * @param since the latest change that could have caused it
 */
public record Discrepancy(
        DiscrepancyType type,
        UUID itemId,
        Severity severity,
        UUID paymentId,
        String paymentReference,
        UUID refundId,
        UUID ledgerTransactionId,
        String expected,
        String observed,
        BigDecimal amount,
        String currency,
        UUID rootId,
        boolean reversedExactly,
        Instant since) {
}
