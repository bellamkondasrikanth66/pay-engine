package com.payengine.account.simulation;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record SimulationRunResponse(
        @Schema(description = "Null only in a recording, which is not a run of this workspace", nullable = true)
        UUID id,
        @Schema(example = "duplicate-payment") String scenarioId,
        String title,
        ExecutionType executionType,
        SimulationStatus status,
        @Schema(description = "What a run with the status PENDING_RECOVERY waits for", nullable = true)
        String waitingFor,
        @Schema(description = "Connects everything that the run has caused in the logs and histories of all services")
        String correlationId,
        Instant createdAt,
        @Schema(nullable = true) Instant completedAt,
        @Schema(nullable = true) Long durationMs,
        @Schema(description = "Why a run ended without a proof", nullable = true) Problem problem,
        @Schema(description = "In the order in which they happened") List<Step> steps,
        SimulationEvidence evidence) {

    static Long duration(Instant from, Instant to) {
        return to == null ? null : Duration.between(from, to).toMillis();
    }

    record Problem(@Schema(example = "TIMED_OUT") String code, String message) {
    }

    record Step(
            String title,
            String detail,
            @Schema(example = "Ledger Service") String source,
            @Schema(description = "According to the service that reported it") Instant occurredAt,
            @Schema(description = "When the simulation learned about it") Instant recordedAt) {
    }
}
