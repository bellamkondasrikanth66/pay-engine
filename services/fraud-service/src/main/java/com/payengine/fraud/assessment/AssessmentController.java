package com.payengine.fraud.assessment;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Assessments")
@RestController
@RequestMapping("/api/v1/fraud")
class AssessmentController {

    private final RiskAssessmentService assessmentService;

    AssessmentController(RiskAssessmentService assessmentService) {
        this.assessmentService = assessmentService;
    }

    @Operation(summary = "Get an assessment with the result of every rule")
    @ApiResponse(responseCode = "200", description = "The assessment")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/assessments/{id}")
    AssessmentDetails get(@PathVariable UUID id) {
        return assessmentService.get(id);
    }

    @Operation(summary = "Get the assessment of a payment",
            description = "Not found if the payment has not been assessed, whether or not it exists.")
    @ApiResponse(responseCode = "200", description = "The assessment")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/payments/{paymentId}/assessment")
    AssessmentDetails getByPayment(@PathVariable UUID paymentId) {
        return assessmentService.getByPayment(paymentId);
    }
}
