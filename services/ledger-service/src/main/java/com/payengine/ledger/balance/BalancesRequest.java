package com.payengine.ledger.balance;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

record BalancesRequest(
        @NotEmpty @Size(max = 50) @Schema(description = "IDs of accounts in the account service")
        List<UUID> accountId) {
}
