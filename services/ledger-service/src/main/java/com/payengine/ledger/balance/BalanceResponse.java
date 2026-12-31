package com.payengine.ledger.balance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.money.Currency;

public record BalanceResponse(UUID accountId, BigDecimal balance, Currency currency, Instant updatedAt) {

    static BalanceResponse of(UUID accountId, AccountBalance balance) {
        return new BalanceResponse(accountId, balance.getBalance().amount(), balance.getCurrency(),
                balance.getUpdatedAt());
    }
}
