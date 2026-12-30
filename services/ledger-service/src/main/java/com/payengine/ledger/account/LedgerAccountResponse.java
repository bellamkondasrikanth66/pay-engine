package com.payengine.ledger.account;

import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.money.Currency;

public record LedgerAccountResponse(UUID accountId, Currency currency, Instant createdAt) {

    static LedgerAccountResponse from(LedgerAccount account) {
        return new LedgerAccountResponse(account.getExternalAccountId(), account.getCurrency(),
                account.getCreatedAt());
    }
}
