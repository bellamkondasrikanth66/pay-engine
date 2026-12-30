package com.payengine.fraud.alert;

import java.time.Instant;
import java.util.UUID;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.scoring.RiskLevel;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

/** Query parameters for listing alerts. */
public record FraudAlertSearchRequest(
        UUID paymentId,
        @Schema(description = "Only alerts about payments from this account") UUID accountId,
        RiskLevel riskLevel,
        RiskDecision decision,
        @Schema(description = "Only alerts to which this rule contributed") FraudRuleType ruleCode,
        @Schema(description = "Created at or after this time") Instant from,
        @Schema(description = "Created before this time") Instant to,
        @Min(0) @Max(1_000_000) @Schema(defaultValue = "0") Integer page,
        @Min(1) @Max(100) @Schema(defaultValue = "20") Integer size,
        @Pattern(regexp = "(createdAt|riskScore)(,(asc|desc))?",
                message = "must be createdAt or riskScore, optionally followed by ,asc or ,desc")
        @Schema(defaultValue = "createdAt,desc", description = "Field to sort by and an optional direction")
        String sort) {

    public FraudAlertSearchRequest {
        page = page == null ? 0 : page;
        size = size == null ? 20 : size;
        sort = sort == null ? "createdAt,desc" : sort;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }

    /** The ID breaks ties, so that rows never move between pages. */
    String orderBy() {
        return (sort.startsWith("riskScore") ? "risk_score" : "created_at")
                + (sort.endsWith(",desc") ? " DESC" : " ASC") + ", id";
    }
}
