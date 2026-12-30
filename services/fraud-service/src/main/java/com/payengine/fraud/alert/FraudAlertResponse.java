package com.payengine.fraud.alert;

import java.time.Instant;
import java.util.UUID;

import com.payengine.fraud.scoring.RiskLevel;
import io.swagger.v3.oas.annotations.media.Schema;

public record FraudAlertResponse(
        UUID id,
        UUID assessmentId,
        UUID paymentId,
        @Schema(description = "The account that would have paid") UUID accountId,
        @Schema(description = "MEDIUM for a payment that is held, HIGH for one that was blocked") RiskLevel severity,
        int riskScore,
        FraudAlertStatus status,
        @Schema(description = "The explanation of the decision") String reason,
        Instant createdAt) {
}
