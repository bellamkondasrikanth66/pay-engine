package com.payengine.payment.verification;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/** What became of an event, without its content. */
record VerificationEvent(
        @Schema(description = "The same ID that consumers see") UUID id,
        @Schema(example = "PAYMENT_COMPLETED") String type,
        @Schema(description = "When it was stored, together with the change") Instant storedAt,
        @Schema(description = "When Kafka had confirmed it; null as long as it waits") Instant publishedAt,
        int attempts) {
}
