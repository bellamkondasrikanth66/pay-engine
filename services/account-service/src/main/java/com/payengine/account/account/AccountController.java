package com.payengine.account.account;

import java.net.URI;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@Tag(name = "Accounts")
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "Open an account for an existing customer",
            description = "The service generates the account number. New accounts are ACTIVE.")
    @ApiResponse(responseCode = "201", description = "Account opened; the Location header holds its URL")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @PostMapping
    public ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
        AccountResponse account = accountService.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .build(account.id());
        return ResponseEntity.created(location).body(account);
    }

    @Operation(summary = "Get an account")
    @ApiResponse(responseCode = "200", description = "The account")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/{id}")
    public AccountResponse get(@PathVariable UUID id) {
        return accountService.get(id);
    }

    @Operation(summary = "List accounts",
            description = "Filters are combined. Accounts with equal sort values are ordered by ID.")
    @ApiResponse(responseCode = "200", description = "One page of matching accounts")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping
    public AccountPageResponse search(@Valid @ParameterObject @ModelAttribute AccountSearchRequest request) {
        return accountService.search(request);
    }

    @Operation(summary = "Freeze or reactivate an account",
            description = "Requesting the current status succeeds and changes nothing.")
    @ApiResponse(responseCode = "200", description = "The account with the requested status")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "409", ref = "Conflict")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @PatchMapping("/{id}/status")
    public AccountResponse changeStatus(@PathVariable UUID id,
            @Valid @RequestBody UpdateAccountStatusRequest request) {
        return accountService.changeStatus(id, request.status());
    }
}
