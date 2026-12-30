package com.payengine.payment.review;

import java.util.UUID;

import com.payengine.operator.Operator;

/** @param refundId only for checking a refund */
record ReviewCommand(ActionType type, UUID paymentId, UUID refundId, UUID actionId, String reason,
        String operator) {

    static ReviewCommand of(ActionType type, UUID paymentId, UUID refundId, ReviewActionRequest request,
            Operator operator) {
        return new ReviewCommand(type, paymentId, refundId, request.actionId(), request.reason(), operator.name());
    }
}
