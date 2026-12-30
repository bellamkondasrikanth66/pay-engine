package com.payengine.fraud.ruleset;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/** Fields that are left out keep their values. */
record UpdateRuleRequest(
        @NotNull @Schema(description = "The version the change is based on. If the rule has changed since, the "
                + "request is refused") Integer expectedVersion,
        @NotBlank @Size(max = 255) @Schema(example = "Lower threshold during the demonstration") String changeReason,
        Boolean enabled,
        @Min(0) @Max(100) Integer riskPoints,
        @Schema(type = "object", description = "All thresholds of the rule",
                example = "{\"minimumAmount\": 4000.00}") JsonNode configuration) {

    @AssertTrue(message = "enabled, riskPoints or configuration is required")
    @Schema(hidden = true)
    public boolean isChange() {
        return enabled != null || riskPoints != null || configuration != null && !configuration.isNull();
    }
}
