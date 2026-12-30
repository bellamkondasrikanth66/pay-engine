package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.math.RoundingMode;

final class AmountComparison {

    private AmountComparison() {
    }

    /** The threshold itself triggers the rule. */
    static FraudRule.Finding compare(BigDecimal amount, BigDecimal minimum) {
        boolean triggered = amount.compareTo(minimum) >= 0;
        return new FraudRule.Finding(triggered, amount, minimum, "The amount of " + dollars(amount)
                + (triggered ? " reaches" : " is below") + " " + dollars(minimum) + ".");
    }

    /** A threshold may be stored as 5000 or 5000.00, which is the same amount. */
    static String dollars(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
