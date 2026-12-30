package com.payengine.fraud.ruleset;

import java.time.Instant;
import java.util.UUID;

import com.payengine.fraud.rule.FraudRuleConfiguration;
import com.payengine.fraud.rule.FraudRuleType;
import io.swagger.v3.oas.annotations.media.Schema;

/** A rule as it is applied now. */
public record RuleResponse(
        UUID id,
        FraudRuleType ruleCode,
        String name,
        String description,
        boolean enabled,
        @Schema(description = "Send this as expectedVersion when changing the rule") int currentVersion,
        int riskPoints,
        boolean hardBlock,
        @Schema(type = "object") FraudRuleConfiguration configuration,
        Instant createdAt,
        Instant updatedAt) {
}
