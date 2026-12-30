package com.payengine.payment.verification;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** @param by which time the period and the order refer to */
record PaymentScanRequest(
        @Schema(description = "CREATED covers every payment exactly once. UPDATED covers the payments whose latest "
                + "change is in the period; one that changes during the scan moves to a later period",
                defaultValue = "CREATED") ScanOrder by,
        @Schema(description = "At or after this time; without it, from the beginning") Instant from,
        @NotNull @Schema(description = "Before this time") Instant to,
        @Schema(type = "string", description = "The nextCursor of the previous page") ScanCursor after,
        @Min(1) @Max(500) @Schema(defaultValue = "100") Integer size) {

    PaymentScanRequest {
        by = by == null ? ScanOrder.CREATED : by;
        size = size == null ? 100 : size;
    }

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }

    enum ScanOrder {
        CREATED("created_at"),
        UPDATED("updated_at");

        private final String column;

        ScanOrder(String column) {
            this.column = column;
        }

        String column() {
            return column;
        }
    }
}
