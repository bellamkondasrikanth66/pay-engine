package com.payengine.reconciliation.verification;

/** What can be wrong, with the severity that it has unless there is a reason for a lower one. */
public enum DiscrepancyType {
    MISSING_LEDGER_POSTING(Severity.CRITICAL),
    UNEXPECTED_LEDGER_POSTING(Severity.CRITICAL),
    AMOUNT_MISMATCH(Severity.CRITICAL),
    CURRENCY_MISMATCH(Severity.CRITICAL),
    ACCOUNT_MISMATCH(Severity.CRITICAL),
    DUPLICATE_LEDGER_POSTING(Severity.CRITICAL),
    MISSING_REVERSAL(Severity.HIGH),
    UNEXPECTED_REVERSAL(Severity.HIGH),
    REVERSAL_MISMATCH(Severity.CRITICAL),
    UNMATCHED_LEDGER_TRANSFER(Severity.HIGH),
    PENDING_PAYMENT_WITH_POSTING(Severity.HIGH),
    HELD_PAYMENT_WITH_POSTING(Severity.CRITICAL),
    BALANCE_PROJECTION_MISMATCH(Severity.CRITICAL),
    UNBALANCED_JOURNAL(Severity.CRITICAL),
    NEGATIVE_CUSTOMER_BALANCE(Severity.CRITICAL),
    FUNDING_MISMATCH(Severity.CRITICAL),
    UNKNOWN_OR_INCONCLUSIVE(Severity.MEDIUM);

    private final Severity severity;

    DiscrepancyType(Severity severity) {
        this.severity = severity;
    }

    Severity severity() {
        return severity;
    }
}
