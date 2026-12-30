package com.payengine.payment.review;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.money.Currency;
import com.payengine.payment.payment.FraudAssessment;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.refund.Refund;
import io.swagger.v3.oas.annotations.media.Schema;

/** A payment from an operator's point of view. */
record ReviewResponse(
        UUID paymentId,
        @Schema(example = "PAY-7K3M9QX2ABCD") String paymentReference,
        @Schema(description = "The refund whose outcome is open, if that is why the payment waits") UUID refundId,
        String refundReference,
        PaymentStatus status,
        @Schema(description = "Why the payment waits for an operator; null if it does not") ReviewCategory category,
        @Schema(description = "What an operator can do now") List<ActionType> allowedActions,
        String reasonCode,
        String reason,
        @Schema(example = "6000.00") BigDecimal amount,
        Currency currency,
        UUID sourceAccountId,
        UUID destinationAccountId,
        @Schema(description = "The fraud service's original decision, which no operator can change; null if there "
                + "is none") Assessment assessment,
        Instant createdAt,
        @Schema(description = "Latest change. For a waiting payment, this is when it started to wait")
        Instant updatedAt) {

    record Assessment(UUID id, FraudDecision decision, int riskScore, String riskLevel, List<String> triggeredRules,
            Instant assessedAt) {

        private static Assessment from(FraudAssessment assessment) {
            return assessment == null ? null : new Assessment(assessment.assessmentId(), assessment.decision(),
                    assessment.riskScore(), assessment.riskLevel().name(), assessment.triggeredRules(),
                    assessment.assessedAt());
        }
    }

    /** @param refund the refund under review, or null */
    static ReviewResponse from(Payment payment, Refund refund) {
        ReviewCategory category = ReviewCategory.of(payment);
        return new ReviewResponse(
                payment.getId(),
                payment.getReference(),
                refund == null ? null : refund.getId(),
                refund == null ? null : refund.getReference(),
                payment.getStatus(),
                category,
                category == null ? List.of() : category.actions().stream().sorted().toList(),
                payment.getFailureCode(),
                payment.getFailureReason(),
                payment.getAmount().amount(),
                payment.getCurrency(),
                payment.getSourceAccountId(),
                payment.getDestinationAccountId(),
                Assessment.from(payment.getFraudAssessment()),
                payment.getCreatedAt(),
                payment.getUpdatedAt());
    }
}
