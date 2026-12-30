package com.payengine.fraud.assessment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For the payment service only. The gateway must never expose this path. */
@Tag(name = "Internal assessments")
@RestController
@RequestMapping("/internal/v1/fraud/assessments")
class InternalAssessmentController {

    private final RiskAssessmentService assessmentService;

    InternalAssessmentController(RiskAssessmentService assessmentService) {
        this.assessmentService = assessmentService;
    }

    @Operation(summary = "Assess a payment before any money moves",
            description = "Safe to repeat: a payment is assessed once, and every further request with the same "
                    + "details returns that assessment, even if the rules have changed since.")
    @ApiResponse(responseCode = "200", description = "The assessment")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Busy")
    @PostMapping
    AssessmentResponse assess(@Valid @RequestBody AssessmentRequest request) {
        return assessmentService.assess(request);
    }
}
