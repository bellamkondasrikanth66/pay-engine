package com.payengine.payment.review;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.payment.PaymentApproval;
import io.swagger.v3.oas.annotations.media.Schema;

record ReviewDetailsResponse(
        ReviewResponse review,
        @Schema(description = "Every action on this payment and its refunds, oldest first, including refused ones")
        List<OperatorActionResponse> actions,
        List<Approval> approvals) {

    record Approval(
            UUID id,
            @Schema(description = "The assessment that the operator decided about") UUID assessmentId,
            String operator,
            Instant approvedAt,
            @Schema(description = "The payment must first be sent before this time") Instant expiresAt) {

        static Approval from(PaymentApproval approval) {
            return new Approval(approval.getId(), approval.getFraudAssessmentId(), approval.getOperator(),
                    approval.getApprovedAt(), approval.getExpiresAt());
        }
    }
}
