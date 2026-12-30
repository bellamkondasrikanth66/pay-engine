package com.payengine.fraud.assessment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;

/** A valid request in its canonical form, so that 10 and 10.00 are the same amount. */
record PaymentToAssess(UUID paymentId, UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount,
        String currency) {

    private static final int SCALE = 2;

    /** Fits a NUMERIC(19, 2) column. */
    private static final int MAX_INTEGER_DIGITS = 17;

    PaymentToAssess {
        if (sourceAccountId.equals(destinationAccountId)) {
            throw new FraudException(ErrorCode.INVALID_FRAUD_REQUEST,
                    "The source and destination accounts must be different.");
        }
        if (!"USD".equals(currency)) {
            throw new FraudException(ErrorCode.UNSUPPORTED_CURRENCY, "Only USD is supported.");
        }
        // The size is checked before the scale is changed: expanding a value such as
        // 1E+999999999 would exhaust the memory.
        if (amount.signum() <= 0 || (long) amount.precision() - amount.scale() > MAX_INTEGER_DIGITS
                || amount.stripTrailingZeros().scale() > SCALE) {
            throw new FraudException(ErrorCode.INVALID_AMOUNT, "The amount must be greater than zero, with at most "
                    + MAX_INTEGER_DIGITS + " digits before and " + SCALE + " after the decimal point.");
        }
        amount = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    /** Without the payment's ID, which is what the fingerprint is looked up by. */
    String fingerprint() {
        return RequestFingerprint.of(sourceAccountId, destinationAccountId, amount, currency);
    }
}
