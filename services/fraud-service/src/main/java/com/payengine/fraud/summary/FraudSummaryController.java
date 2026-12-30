package com.payengine.fraud.summary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Fraud statistics")
@RestController
@RequestMapping("/api/v1/fraud/summary")
class FraudSummaryController {

    private final FraudSummaryService summaryService;

    FraudSummaryController(FraudSummaryService summaryService) {
        this.summaryService = summaryService;
    }

    @Operation(summary = "Calculate fraud statistics",
            description = "Covers the payments assessed in the given period, or all assessed payments.")
    @ApiResponse(responseCode = "200", description = "The statistics")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    FraudSummaryResponse summarize(@Valid @ParameterObject @ModelAttribute FraudSummaryRequest request) {
        return summaryService.summarize(request);
    }
}
