package com.payengine.account.simulation;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.media.Schema;

/** An earlier run in a test environment. It says so itself, and it never has the ID of a run. */
@Schema(description = "An earlier run in an isolated test environment. Nothing of it happened in this workspace")
record RecordedSimulation(
        @Schema(description = "Version of PayEngine that was recorded", example = "0.1.0") String version,
        @Schema(description = "Git commit that was recorded", example = "4c092d5") String commit,
        LocalDate capturedOn,
        String environment,
        SimulationRunResponse run) {

    RecordedSimulation {
        if (version == null || commit == null || capturedOn == null || environment == null || run == null) {
            throw new IllegalArgumentException("A recording has to say where it comes from");
        }
        if (run.executionType() != ExecutionType.RECORDED || run.id() != null) {
            throw new IllegalArgumentException("A recording must not look like a run");
        }
        if (run.status() != SimulationStatus.PASSED || run.steps().isEmpty()) {
            throw new IllegalArgumentException("A recording shows a complete demonstration");
        }
    }
}
