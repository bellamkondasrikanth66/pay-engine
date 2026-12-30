package com.payengine.ledger.account;

import com.payengine.ledger.account.LedgerAccountService.ProvisioningResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Internal: accounts")
@RestController
@RequestMapping("/internal/v1/ledger/accounts")
public class LedgerAccountController {

    private final LedgerAccountService accountService;

    public LedgerAccountController(LedgerAccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "Create the ledger account for an existing customer account",
            description = "The balance starts at zero. Repeating the request returns the same ledger account.")
    @ApiResponse(responseCode = "201", description = "Ledger account created")
    @ApiResponse(responseCode = "200", description = "The ledger account already existed")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @ApiResponse(responseCode = "503", ref = "Unavailable")
    @PostMapping
    public ResponseEntity<LedgerAccountResponse> provision(
            @Valid @RequestBody ProvisionLedgerAccountRequest request) {
        ProvisioningResult result = accountService.provision(request.accountId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.account());
    }
}
