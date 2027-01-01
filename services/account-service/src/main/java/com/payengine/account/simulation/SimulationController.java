package com.payengine.account.simulation;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.account.simulation.SimulationRuns.StartedRun;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** A visitor chooses a scenario, and nothing else about it. */
@Tag(name = "Simulation Lab")
@RestController
class SimulationController {

    private final SimulationCatalog catalog;

    private final SimulationRuns runs;

    private final SimulationRecordings recordings;

    private final SimulationProperties simulations;

    SimulationController(SimulationCatalog catalog, SimulationRuns runs, SimulationRecordings recordings,
            SimulationProperties simulations) {
        this.catalog = catalog;
        this.runs = runs;
        this.recordings = recordings;
        this.simulations = simulations;
    }

    @Operation(summary = "List all simulations", description = "With the latest result in this workspace.")
    @ApiResponse(responseCode = "200", description = "The simulations, in a fixed order")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/simulations")
    SimulationCatalogResponse list() {
        Map<String, SimulationRunSummary> latest = runs.findLatestResults();
        List<SimulationResponse> all = catalog.definitions().stream()
                .map(definition -> describe(definition, latest.get(definition.id()))).toList();
        return new SimulationCatalogResponse(all, runs.countRuns(), simulations.maxRuns(),
                runs.findUnfinished().orElse(null));
    }

    @Operation(summary = "Get a simulation")
    @ApiResponse(responseCode = "200", description = "The simulation")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/simulations/{scenarioId}")
    SimulationResponse get(@PathVariable String scenarioId) {
        SimulationDefinition definition = catalog.find(scenarioId).orElseThrow(SimulationException::unknownScenario);
        return describe(definition, runs.findLatestResults().get(scenarioId));
    }

    @Operation(summary = "Get the recorded demonstration of a simulation",
            description = "An earlier run in a test environment. Only some simulations have one.")
    @ApiResponse(responseCode = "200", description = "The recording, with the version and the date")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/simulations/{scenarioId}/recording")
    RecordedSimulation getRecording(@PathVariable String scenarioId) {
        return recordings.find(scenarioId).orElseThrow(SimulationException::noRecording);
    }

    @Operation(summary = "Start a simulation",
            description = "It is executed in the background. Follow the Location header. Repeating the request with "
                    + "the same key returns the same run.")
    @ApiResponse(responseCode = "202", description = "The run is stored")
    @ApiResponse(responseCode = "200", description = "An earlier request with this key has started it")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @PostMapping("/api/v1/simulations/{scenarioId}/runs")
    ResponseEntity<SimulationRunResponse> start(@PathVariable String scenarioId,
            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[A-Za-z0-9._:-]{1,255}", message = "must have 1 to 255 letters, digits or . _ : -")
            String key) {
        StartedRun started = runs.start(scenarioId, key);
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/v1/simulation-runs/{id}")
                .build(started.run().id());
        return ResponseEntity.status(started.repeated() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .location(location)
                .header("Idempotent-Replayed", Boolean.toString(started.repeated()))
                .body(started.run());
    }

    @Operation(summary = "List the simulation runs of this workspace", description = "Newest first.")
    @ApiResponse(responseCode = "200", description = "One page of runs")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/simulation-runs")
    SimulationRunPage search(@RequestParam(defaultValue = "0") @Min(0) @Max(1000) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size) {
        return runs.search(page, size);
    }

    @Operation(summary = "Get a simulation run", description = "With its steps and its evidence so far.")
    @ApiResponse(responseCode = "200", description = "The run")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/simulation-runs/{id}")
    SimulationRunResponse getRun(@PathVariable UUID id) {
        return runs.get(id);
    }

    private SimulationResponse describe(SimulationDefinition definition, SimulationRunSummary latest) {
        String reason = runs.whyUnavailable(definition).orElse(null);
        return new SimulationResponse(definition.id(), definition.title(), definition.description(),
                definition.category(), definition.concept(), definition.executionType(), definition.services(),
                definition.initialBalance(), definition.amount(), definition.requests(), definition.payments(),
                definition.expectedResults(), definition.typicalDuration().toMillis(), reason == null, reason,
                recordings.find(definition.id()).isPresent(), latest);
    }
}
