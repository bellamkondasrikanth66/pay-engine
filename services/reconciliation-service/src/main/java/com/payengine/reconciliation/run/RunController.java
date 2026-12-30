package com.payengine.reconciliation.run;

import java.net.URI;
import java.util.UUID;

import com.payengine.operator.Operator;
import com.payengine.operator.OperatorOnly;
import com.payengine.reconciliation.exception.ErrorCode;
import com.payengine.reconciliation.exception.ReconciliationException;
import com.payengine.reconciliation.operation.OperatorActionResponses;
import com.payengine.reconciliation.operation.OperatorActions;
import com.payengine.reconciliation.operation.OperatorActions.Recorded;
import com.payengine.reconciliation.operation.OperatorActions.Result;
import com.payengine.reconciliation.operation.OperatorCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Reconciliation runs")
@RestController
@RequestMapping(RunController.PATH)
class RunController {

    static final String PATH = "/api/v1/reconciliation/runs";

    private final RunStore runs;

    private final OperatorActions actions;

    RunController(RunStore runs, OperatorActions actions) {
        this.runs = runs;
        this.actions = actions;
    }

    @Operation(summary = "Request a run",
            description = "Available only in local operator mode. The run starts within seconds, and its progress can "
                    + "be read with the returned address. Only one run can be active. It reads from other services "
                    + "and never changes them.")
    @ApiResponse(responseCode = "202", description = "The requested run. Repeating the same request returns the same "
            + "run")
    @OperatorActionResponses
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping
    ResponseEntity<RunResponse> start(@Valid @RequestBody StartRunRequest request,
            @Parameter(hidden = true) Operator operator) {
        Recorded recorded = actions.perform(new OperatorCommand(request.actionId(), OperatorCommand.Type.START_RUN,
                null, request.type().name(), operator.name(), request.reason()),
                () -> runs.create(request.type(), operator.name(), null).map(Result::accepted)
                        .orElseGet(() -> Result.refused(ErrorCode.RUN_ALREADY_ACTIVE,
                                "Another run is active. Wait for it to finish.")));
        return ResponseEntity.accepted()
                .location(URI.create(PATH + "/" + recorded.targetId()))
                .header(OperatorActions.REPLAYED_HEADER, Boolean.toString(recorded.replayed()))
                .body(get(recorded.targetId()));
    }

    @Operation(summary = "List runs", description = "Filters are combined. Runs with equal times are ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching runs")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    RunPageResponse search(@Valid @ParameterObject @ModelAttribute RunSearchRequest request) {
        return RunPageResponse.of(runs.search(request), request, runs.count(request));
    }

    @Operation(summary = "Get a run and its progress")
    @ApiResponse(responseCode = "200", description = "The run")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    RunResponse get(@PathVariable UUID id) {
        return RunResponse.from(runs.find(id).orElseThrow(() -> new ReconciliationException(
                ErrorCode.RUN_NOT_FOUND, "Run " + id + " was not found.")));
    }
}
