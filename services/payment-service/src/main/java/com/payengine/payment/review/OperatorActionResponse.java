package com.payengine.payment.review;

import java.time.Instant;
import java.util.UUID;

import com.payengine.payment.payment.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

record OperatorActionResponse(
        UUID actionId,
        ActionType type,
        UUID refundId,
        String operator,
        String reason,
        ActionOutcome outcome,
        @Schema(description = "Why the action was refused; otherwise null") String refusalCode,
        PaymentStatus previousStatus,
        @Schema(description = "The status directly after the action. An approved payment continues from here")
        PaymentStatus newStatus,
        @Schema(description = "What the ledger returned, whether or not it matched") UUID ledgerTransactionId,
        Instant occurredAt) {

    static OperatorActionResponse from(OperatorAction action) {
        return new OperatorActionResponse(
                action.getActionId(),
                action.getActionType(),
                action.getRefundId(),
                action.getOperator(),
                action.getReason(),
                action.getOutcome(),
                action.getRefusalCode() == null ? null : action.getRefusalCode().name(),
                action.getPreviousStatus(),
                action.getNewStatus(),
                action.getLedgerTransactionId(),
                action.getOccurredAt());
    }
}
