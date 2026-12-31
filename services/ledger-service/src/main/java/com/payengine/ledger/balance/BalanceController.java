package com.payengine.ledger.balance;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.account.LedgerAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Ledger")
@RestController
public class BalanceController {

    private final LedgerAccountService accountService;

    private final AccountBalanceRepository balances;

    public BalanceController(LedgerAccountService accountService, AccountBalanceRepository balances) {
        this.accountService = accountService;
        this.balances = balances;
    }

    @Operation(summary = "Get an account's balance", description = "The ID is the account service's account ID.")
    @ApiResponse(responseCode = "200", description = "The current balance")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "404", ref = "NotFound")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/ledger/accounts/{id}/balance")
    public BalanceResponse get(@PathVariable UUID id) {
        LedgerAccount account = accountService.getWallet(id);
        AccountBalance balance = balances.findById(account.getId()).orElseThrow();
        return BalanceResponse.of(id, balance);
    }

    @Operation(summary = "Get the balances of several accounts", description = "At most 50. Accounts without a "
            + "ledger account are left out, and all balances belong to the same moment.")
    @ApiResponse(responseCode = "200", description = "The balances, ordered by account ID")
    @ApiResponse(responseCode = "400", ref = "BadRequest")
    @ApiResponse(responseCode = "500", ref = "InternalError")
    @GetMapping("/api/v1/ledger/balances")
    public List<BalanceResponse> getAll(@Valid @ParameterObject @ModelAttribute BalancesRequest request) {
        return balances.findByAccountIds(request.accountId()).stream()
                .map(found -> BalanceResponse.of(found.accountId(), found.balance()))
                .toList();
    }
}
