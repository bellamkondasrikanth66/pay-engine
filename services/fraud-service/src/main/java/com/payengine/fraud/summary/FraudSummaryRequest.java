package com.payengine.fraud.summary;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;

/** What the statistics cover. */
record FraudSummaryRequest(
        @Schema(description = "Assessed at or after this time") Instant from,
        @Schema(description = "Assessed before this time") Instant to) {

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }
}
