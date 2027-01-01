package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** A scenario as a visitor sees it. */
record SimulationResponse(
        @Schema(example = "duplicate-payment") String id,
        String title,
        String description,
        SimulationDefinition.Category category,
        @Schema(example = "Durable idempotency") String concept,
        @Schema(description = "LIVE or CONTROLLED_FAILURE") ExecutionType executionType,
        List<String> services,
        @Schema(description = "Virtual money that the paying account starts with", nullable = true)
        BigDecimal initialBalance,
        @Schema(description = "Amount of each payment", nullable = true) BigDecimal amount,
        @Schema(description = "Requests for payments and refunds") int requests,
        @Schema(description = "How many of the visitor's payments a run uses") int payments,
        List<String> expectedResults,
        @Schema(description = "Measured in an isolated test environment") long typicalDurationMs,
        boolean available,
        @Schema(description = "Why it cannot be started here", nullable = true) String unavailableReason,
        boolean hasRecording,
        @Schema(description = "The latest finished run in this workspace", nullable = true)
        SimulationRunSummary latestRun) {
}
