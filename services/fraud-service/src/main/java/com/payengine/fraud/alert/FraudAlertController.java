package com.payengine.fraud.alert;

import java.util.UUID;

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

@Tag(name = "Fraud alerts")
@RestController
@RequestMapping("/api/v1/fraud/alerts")
class FraudAlertController {

    private final FraudAlerts alerts;

    FraudAlertController(FraudAlerts alerts) {
        this.alerts = alerts;
    }

    @Operation(summary = "List alerts", description = "Filters are combined. Alerts with equal sort values are "
            + "ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching alerts")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    FraudAlertPageResponse search(@Valid @ParameterObject @ModelAttribute FraudAlertSearchRequest request) {
        return alerts.search(request);
    }

    @Operation(summary = "Get an alert")
    @ApiResponse(responseCode = "200", description = "The alert")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    FraudAlertResponse get(@PathVariable UUID id) {
        return alerts.get(id);
    }
}
