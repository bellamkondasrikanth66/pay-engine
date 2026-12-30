package com.payengine.fraud.rule;

import java.math.BigDecimal;

final class AmountComparison {

    private AmountComparison() {
    }

    /** The threshold itself triggers the rule. */
    static FraudRule.Finding compare(BigDecimal amount, BigDecimal minimum) {
        boolean triggered = amount.compareTo(minimum) >= 0;
        return new FraudRule.Finding(triggered, amount, minimum, "The amount of $" + amount.toPlainString()
                + (triggered ? " reaches" : " is below") + " $" + minimum.toPlainString() + ".");
    }
}
