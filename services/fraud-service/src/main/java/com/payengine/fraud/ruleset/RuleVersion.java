package com.payengine.fraud.ruleset;

import java.time.Instant;

import com.payengine.fraud.rule.FraudRuleConfiguration;
import io.swagger.v3.oas.annotations.media.Schema;

/** The content of a rule from one change to the next. */
public record RuleVersion(
        int version,
        @Schema(description = "The version of the whole rule set that began with this change") int rulesetVersion,
        boolean enabled,
        @Schema(description = "Added to the score if the rule is triggered") int riskPoints,
        @Schema(description = "Whether the rule blocks a payment on its own") boolean hardBlock,
        @Schema(description = "The thresholds. Their names depend on the rule", type = "object")
        FraudRuleConfiguration configuration,
        String changeReason,
        Instant createdAt) {
}
