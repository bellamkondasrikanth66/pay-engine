package com.payengine.reconciliation.event;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/** What all events have in common. Names only the fields used here and ignores all others. */
record EventEnvelope(
        @NotNull UUID eventId,
        @NotBlank @Size(max = 50) String eventType,
        @NotNull UUID workspaceId,
        @NotNull UUID aggregateId,
        @NotNull @Positive Long aggregateSequence,
        @NotNull @Pattern(regexp = "[A-Za-z0-9._-]{1,64}") String correlationId,
        @NotNull Instant occurredAt,
        @NotNull JsonNode payload) {
}
