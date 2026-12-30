package com.payengine.ledger.money;

import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;

public enum Currency {
    USD;

    public static Currency parse(String code) {
        for (Currency currency : values()) {
            if (currency.name().equals(code)) {
                return currency;
            }
        }
        throw new LedgerException(ErrorCode.UNSUPPORTED_CURRENCY, "Only USD is supported.");
    }
}
