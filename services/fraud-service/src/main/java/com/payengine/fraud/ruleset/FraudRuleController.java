package com.payengine.fraud.ruleset;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Fraud rules")
@RestController
@RequestMapping("/api/v1/fraud/rules")
class FraudRuleController {

    private final FraudRuleService ruleService;

    FraudRuleController(FraudRuleService ruleService) {
        this.ruleService = ruleService;
    }

    @Operation(summary = "List all rules as they are applied now", description = "Ordered by code.")
    @ApiResponse(responseCode = "200", description = "The rules, including disabled ones")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    List<RuleResponse> getAll() {
        return ruleService.getAll();
    }

    @Operation(summary = "Get a rule with all its versions")
    @ApiResponse(responseCode = "200", description = "The rule")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    RuleDetails get(@PathVariable UUID id) {
        return ruleService.get(id);
    }
}
