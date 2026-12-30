package com.payengine.payment.money;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;

/**
 * A USD amount from 0.00 to the largest value the database can store. The scale is always
 * two, so equal amounts are equal objects. It has no arithmetic, because only the ledger
 * calculates balances.
 */
public record Money(BigDecimal amount) {

    private static final int SCALE = 2;

    /** Fits a NUMERIC(19, 2) column. */
    private static final int MAX_INTEGER_DIGITS = 17;

    public Money {
        amount = normalize(amount);
    }

    /** Creates an amount for a payment, which must be more than zero. */
    public static Money ofPayment(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new PaymentException(ErrorCode.INVALID_AMOUNT, "The amount must be greater than zero.");
        }
        return new Money(amount);
    }

    private static BigDecimal normalize(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        if (value.signum() < 0) {
            throw new PaymentException(ErrorCode.INVALID_AMOUNT, "The amount must not be negative.");
        }
        // Check the size before changing the scale: expanding a value such as 1E+999999999
        // would exhaust the memory.
        if ((long) value.precision() - value.scale() > MAX_INTEGER_DIGITS) {
            throw new PaymentException(ErrorCode.INVALID_AMOUNT, "The amount is too large.");
        }
        if (value.stripTrailingZeros().scale() > SCALE) {
            throw new PaymentException(ErrorCode.INVALID_AMOUNT, "The amount must have at most two decimal places.");
        }
        return value.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
