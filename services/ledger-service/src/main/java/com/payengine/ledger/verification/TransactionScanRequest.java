package com.payengine.ledger.verification;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** The boundaries are explicit, so repeating a scan covers the same period. */
record TransactionScanRequest(
        @Schema(description = "Posted at or after this time; without it, from the beginning") Instant from,
        @NotNull @Schema(description = "Posted before this time") Instant to,
        @Schema(type = "string", description = "The nextCursor of the previous page") ScanCursor after,
        @Min(1) @Max(500) @Schema(defaultValue = "100") Integer size) {

    TransactionScanRequest {
        size = size == null ? 100 : size;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }
}
