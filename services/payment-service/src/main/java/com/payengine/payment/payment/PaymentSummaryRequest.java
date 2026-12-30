package com.payengine.payment.payment;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;

/** The period that the statistics cover. */
record PaymentSummaryRequest(
        @Schema(description = "Created at or after this time") Instant from,
        @Schema(description = "Created before this time") Instant to) {

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }
}
