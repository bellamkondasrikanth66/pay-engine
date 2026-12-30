package com.payengine.reconciliation.finding;

import java.util.UUID;

import com.payengine.reconciliation.exception.ErrorCode;
import com.payengine.reconciliation.exception.ReconciliationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Findings", description = "Differences that both services confirmed.")
@RestController
@RequestMapping("/api/v1/reconciliation/findings")
class FindingController {

    private final FindingRepository findings;

    FindingController(FindingRepository findings) {
        this.findings = findings;
    }

    @Operation(summary = "List findings",
            description = "Filters are combined. Findings with equal sort values are ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching findings")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    FindingPageResponse search(@Valid @ParameterObject @ModelAttribute FindingSearchRequest request) {
        return FindingPageResponse.from(findings.findAll(request.toSpecification(), request.toPageable()));
    }

    @Operation(summary = "Get a finding with its evidence")
    @ApiResponse(responseCode = "200", description = "The finding")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    FindingResponse get(@PathVariable UUID id) {
        return FindingResponse.from(findings.findById(id).orElseThrow(() -> new ReconciliationException(
                ErrorCode.FINDING_NOT_FOUND, "Finding " + id + " was not found.")));
    }
}
