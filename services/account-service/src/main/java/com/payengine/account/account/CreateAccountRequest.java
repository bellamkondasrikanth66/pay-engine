package com.payengine.account.account;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record CreateAccountRequest(
        @NotNull UUID customerId,
        @NotNull AccountType accountType,
        @NotNull Currency currency) {
}
