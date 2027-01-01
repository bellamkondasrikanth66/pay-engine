package com.payengine.account.simulation;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record SimulationRunSummary(
        UUID id,
        @Schema(example = "duplicate-payment") String scenarioId,
        String title,
        ExecutionType executionType,
        SimulationStatus status,
        Instant createdAt,
        @Schema(nullable = true) Instant completedAt,
        @Schema(nullable = true) Long durationMs) {
}
