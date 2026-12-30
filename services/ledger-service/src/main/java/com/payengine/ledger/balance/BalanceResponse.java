package com.payengine.ledger.balance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.ledger.money.Currency;

public record BalanceResponse(UUID accountId, BigDecimal balance, Currency currency, Instant updatedAt) {
}
