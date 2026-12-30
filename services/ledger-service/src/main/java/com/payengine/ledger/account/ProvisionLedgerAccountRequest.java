package com.payengine.ledger.account;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ProvisionLedgerAccountRequest(@NotNull UUID accountId) {
}
