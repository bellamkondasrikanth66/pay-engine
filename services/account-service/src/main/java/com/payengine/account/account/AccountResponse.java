package com.payengine.account.account;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record AccountResponse(
        UUID id,
        @Schema(example = "PE048213977105") String accountNumber,
        UUID customerId,
        @Schema(example = "John Smith") String customerName,
        AccountType accountType,
        Currency currency,
        AccountStatus status,
        Instant createdAt,
        Instant updatedAt) {

    static AccountResponse from(Account account, String customerName) {
        return new AccountResponse(
                account.getId(),
                account.getAccountNumber(),
                account.getCustomerId(),
                customerName,
                account.getAccountType(),
                account.getCurrency(),
                account.getStatus(),
                account.getCreatedAt(),
                account.getUpdatedAt());
    }
}
