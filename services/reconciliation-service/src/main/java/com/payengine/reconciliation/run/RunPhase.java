package com.payengine.reconciliation.run;

/** The steps of a run, in their order. All records are read before the first one is judged. */
public enum RunPhase {
    PAYMENT_SCAN,
    LEDGER_SCAN,
    /** Before the payments, so that they are judged without transactions that no longer exist. */
    LEDGER_CHECK,
    PAYMENT_CHECK,
    /** The ledger's own balances and journal. */
    INTEGRITY_CHECK,
    /** Open findings that this run has not verified yet. */
    FINDING_RECHECK,
    DONE;

    RunPhase next() {
        return values()[ordinal() + 1];
    }
}
