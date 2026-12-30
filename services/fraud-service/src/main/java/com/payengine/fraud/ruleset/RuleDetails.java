package com.payengine.fraud.ruleset;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

/** A rule with everything it has ever been. */
public record RuleDetails(
        @JsonUnwrapped RuleResponse rule,
        @Schema(description = "Newest first") List<RuleVersion> versions) {
}
