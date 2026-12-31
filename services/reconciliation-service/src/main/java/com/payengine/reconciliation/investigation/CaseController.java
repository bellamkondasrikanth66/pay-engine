package com.payengine.reconciliation.investigation;

import java.util.List;
import java.util.UUID;

import com.payengine.operator.Operator;
import com.payengine.operator.OperatorOnly;
import com.payengine.reconciliation.operation.OperatorActions;
import com.payengine.reconciliation.operation.OperatorActions.Recorded;
import com.payengine.reconciliation.operation.OperatorCommand;
import com.payengine.reconciliation.operation.OperatorCommand.Type;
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

@Tag(name = "Investigation cases", description = "How findings are dealt with. Nothing here changes a payment or "
        + "the ledger.")
@RestController
@RequestMapping("/api/v1/reconciliation/cases")
class CaseController {

    private final CaseService cases;

    CaseController(CaseService cases) {
        this.cases = cases;
    }

    @Operation(summary = "List cases",
            description = "Filters are combined. Cases with equal sort values are ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching cases")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    CasePageResponse search(@Valid @ParameterObject @ModelAttribute CaseSearchRequest request) {
        return cases.search(request);
    }

    @Operation(summary = "Get a case with its finding")
    @ApiResponse(responseCode = "200", description = "The case")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    CaseResponse get(@PathVariable UUID id) {
        return cases.get(id);
    }

    @Operation(summary = "Get everything that happened to a case", description = "Oldest first. Entries are permanent.")
    @ApiResponse(responseCode = "200", description = "The history")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}/history")
    List<CaseHistoryEntry> getHistory(@PathVariable UUID id) {
        return cases.getHistory(id);
    }

    @Operation(summary = "Start an investigation",
            description = "Available only in local operator mode. For an open case that nobody investigates "
                    + "yet.")
    @CaseActionResponses
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping("/{id}/investigation")
    ResponseEntity<CaseResponse> startInvestigation(@PathVariable UUID id,
            @Valid @RequestBody CaseDecisionRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(cases.startInvestigation(new OperatorCommand(request.actionId(), Type.START_INVESTIGATION, id,
                "version " + request.version(), operator.name(), request.reason()), request.version()));
    }

    @Operation(summary = "Add a note",
            description = "Available only in local operator mode. Possible at any time, also after the case was "
                    + "closed.")
    @CaseActionResponses
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping("/{id}/notes")
    ResponseEntity<CaseResponse> addNote(@PathVariable UUID id, @Valid @RequestBody CaseActionRequest request,
            @Parameter(hidden = true) Operator operator) {
        return respond(cases.addNote(new OperatorCommand(request.actionId(), Type.ADD_NOTE, id,
                "", operator.name(), request.reason())));
    }

    @Operation(summary = "Verify the finding again",
            description = "Available only in local operator mode. Asks both services. The case is resolved only "
                    + "if they no longer show the difference. If they cannot decide it, the case waits for "
                    + "evidence.")
    @CaseActionResponses
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping("/{id}/recheck")
    ResponseEntity<CaseResponse> recheck(@PathVariable UUID id, @Valid @RequestBody CaseActionRequest request,
            @Parameter(hidden = true) Operator operator) {
        return respond(cases.recheck(new OperatorCommand(request.actionId(), Type.RECHECK_FINDING, id,
                "", operator.name(), request.reason())));
    }

    @Operation(summary = "Acknowledge an exception without financial effect",
            description = "Available only in local operator mode. Only for a transfer or reversal without a "
                    + "payment that the ledger itself has undone completely. The finding is verified again "
                    + "first. It stays visible, and new evidence reopens the case.")
    @CaseActionResponses
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping("/{id}/acknowledgement")
    ResponseEntity<CaseResponse> acknowledge(@PathVariable UUID id, @Valid @RequestBody CaseDecisionRequest request,
            @Parameter(hidden = true) Operator operator) {
        return respond(cases.acknowledge(new OperatorCommand(request.actionId(), Type.ACKNOWLEDGE_EXCEPTION, id,
                "version " + request.version(), operator.name(), request.reason()), request.version()));
    }

    @Operation(summary = "List the test runs that name the case's transaction",
            description = "Read from the registered reports of test runs. The list is empty if no report names the "
                    + "transaction. It then has to stay inconclusive.")
    @ApiResponse(responseCode = "200", description = "The evidence")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}/test-runs")
    List<TestRunEvidence> findTestRuns(@PathVariable UUID id) {
        return cases.findTestRuns(id);
    }

    @Operation(summary = "Classify a transaction as a verified test artifact",
            description = "Available only in local operator mode. Only for a transaction that an event has "
                    + "reported and that neither service knows. The report of a registered test run must name it. "
                    + "Everything is verified again first. The finding stays visible, and new evidence reopens "
                    + "the case.")
    @CaseActionResponses
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @SecurityRequirement(name = "operator")
    @OperatorOnly
    @PostMapping("/{id}/test-artifact")
    ResponseEntity<CaseResponse> classifyAsTestArtifact(@PathVariable UUID id,
            @Valid @RequestBody TestArtifactRequest request, @Parameter(hidden = true) Operator operator) {
        return respond(cases.classifyAsTestArtifact(new OperatorCommand(request.actionId(),
                Type.CLASSIFY_TEST_ARTIFACT, id, "version " + request.version() + ", test run "
                + request.testRunId(), operator.name(), request.reason()), request.version(), request.testRunId()));
    }

    private ResponseEntity<CaseResponse> respond(Recorded recorded) {
        return ResponseEntity.ok()
                .header(OperatorActions.REPLAYED_HEADER, Boolean.toString(recorded.replayed()))
                .body(cases.get(recorded.targetId()));
    }
}
