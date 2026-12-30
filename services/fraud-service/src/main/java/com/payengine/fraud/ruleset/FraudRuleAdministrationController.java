package com.payengine.fraud.ruleset;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Changes rules. There is no login yet that could protect this, so the endpoint does not exist
 * unless the service is started with the {@code local} profile.
 */
@Tag(name = "Fraud rules")
@RestController
@Profile("local")
@RequestMapping("/api/v1/fraud/rules")
class FraudRuleAdministrationController {

    private final FraudRuleService ruleService;

    FraudRuleAdministrationController(FraudRuleService ruleService) {
        this.ruleService = ruleService;
    }

    @Operation(summary = "Change a rule", description = "Records a new version, which applies to the next "
            + "assessment. Earlier assessments do not change. Only available with the local profile.")
    @ApiResponse(responseCode = "200", description = "The rule with its new version")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Busy")
    @PatchMapping("/{id}")
    RuleResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateRuleRequest request) {
        return ruleService.update(id, request);
    }
}
