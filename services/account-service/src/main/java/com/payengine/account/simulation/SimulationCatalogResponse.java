package com.payengine.account.simulation;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record SimulationCatalogResponse(
        List<SimulationResponse> simulations,
        int usedRuns,
        @Schema(description = "How many simulations a workspace can start") int maxRuns,
        @Schema(description = "The run that has to finish before another one can start", nullable = true)
        UUID unfinishedRunId) {
}
