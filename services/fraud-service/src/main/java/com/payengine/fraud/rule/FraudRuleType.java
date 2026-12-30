package com.payengine.fraud.rule;

/** The stable codes of all rules. Each one has exactly one {@link FraudRule}. */
public enum FraudRuleType {
    HIGH_TRANSACTION_AMOUNT,
    HARD_TRANSACTION_LIMIT,
    EXCESSIVE_PAYMENT_VELOCITY,
    HIGH_ROLLING_VOLUME,
    MULTIPLE_BENEFICIARIES,
    REPEATED_PAYMENT_FAILURES
}
