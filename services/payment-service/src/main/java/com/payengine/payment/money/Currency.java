package com.payengine.payment.money;

import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;

public enum Currency {
    USD;

    public static Currency parse(String code) {
        for (Currency currency : values()) {
            if (currency.name().equals(code)) {
                return currency;
            }
        }
        throw new PaymentException(ErrorCode.UNSUPPORTED_CURRENCY, "Only USD is supported.");
    }
}
