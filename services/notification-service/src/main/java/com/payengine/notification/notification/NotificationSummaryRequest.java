package com.payengine.notification.notification;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;

/** What the statistics cover. */
record NotificationSummaryRequest(
        @Schema(description = "Only notifications for this account") UUID accountId,
        @Schema(description = "Created at or after this time") Instant from,
        @Schema(description = "Created before this time") Instant to) {

    @AssertTrue(message = "must be after from")
    @Schema(hidden = true)
    public boolean isTo() {
        return from == null || to == null || to.isAfter(from);
    }
}
