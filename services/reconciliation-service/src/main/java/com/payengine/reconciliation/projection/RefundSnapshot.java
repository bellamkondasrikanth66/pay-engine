package com.payengine.reconciliation.projection;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RefundSnapshot(
        UUID id,
        String refundReference,
        RefundStatus status,
        BigDecimal amount,
        String currency,
        UUID ledgerReferenceId,
        UUID originalLedgerTransactionId,
        UUID ledgerReversalId) {
}
