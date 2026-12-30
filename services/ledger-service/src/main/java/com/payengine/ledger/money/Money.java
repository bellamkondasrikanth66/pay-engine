package com.payengine.ledger.money;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;

/**
 * A USD amount from 0.00 to the largest value the database can store. The scale is always
 * two, so equal amounts are equal objects. Values that would need rounding are rejected.
 */
public record Money(BigDecimal amount) {

    /** The largest value of a NUMERIC(19, 2) column. */
    public static final Money MAX = new Money(new BigDecimal("99999999999999999.99"));

    public static final Money ZERO = new Money(BigDecimal.ZERO);

    private static final int SCALE = 2;

    private static final int MAX_INTEGER_DIGITS = 17;

    public Money {
        amount = normalize(amount);
    }

    /** Creates an amount for a posting, which must be more than zero. */
    public static Money ofPosting(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new LedgerException(ErrorCode.INVALID_AMOUNT, "The amount must be greater than zero.");
        }
        return new Money(amount);
    }

    public Money plus(Money other) {
        BigDecimal sum = amount.add(other.amount);
        if (sum.compareTo(MAX.amount) > 0) {
            throw new LedgerException(ErrorCode.BALANCE_LIMIT_EXCEEDED,
                    "The operation would exceed the largest supported balance.");
        }
        return new Money(sum);
    }

    public Money minus(Money other) {
        if (isLessThan(other)) {
            throw new LedgerException(ErrorCode.INSUFFICIENT_FUNDS,
                    "The account does not have enough funds for this operation.");
        }
        return new Money(amount.subtract(other.amount));
    }

    public boolean isLessThan(Money other) {
        return amount.compareTo(other.amount) < 0;
    }

    private static BigDecimal normalize(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        if (value.signum() < 0) {
            throw new LedgerException(ErrorCode.INVALID_AMOUNT, "The amount must not be negative.");
        }
        // Check the size before changing the scale: expanding a value such as 1E+999999999
        // would exhaust the memory.
        if ((long) value.precision() - value.scale() > MAX_INTEGER_DIGITS) {
            throw new LedgerException(ErrorCode.INVALID_AMOUNT, "The amount is larger than the ledger supports.");
        }
        if (value.stripTrailingZeros().scale() > SCALE) {
            throw new LedgerException(ErrorCode.INVALID_AMOUNT, "The amount must have at most two decimal places.");
        }
        return value.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
