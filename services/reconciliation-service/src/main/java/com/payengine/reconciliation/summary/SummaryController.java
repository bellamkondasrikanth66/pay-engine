package com.payengine.reconciliation.summary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Reconciliation summary")
@RestController
@RequestMapping("/api/v1/reconciliation/summary")
class SummaryController {

    private final SummaryQueries summaries;

    SummaryController(SummaryQueries summaries) {
        this.summaries = summaries;
    }

    @Operation(summary = "Get the current state of reconciliation",
            description = "Calculated from stored records. Look at the times and the result of the latest run before "
                    + "relying on the numbers.")
    @ApiResponse(responseCode = "200", description = "The summary")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    SummaryResponse get() {
        return summaries.summarize();
    }
}
