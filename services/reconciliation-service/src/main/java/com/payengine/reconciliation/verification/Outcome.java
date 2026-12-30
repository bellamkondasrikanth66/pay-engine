package com.payengine.reconciliation.verification;

/** The result of verifying one payment or ledger transaction. */
public enum Outcome {
    /** Both services tell the same story. */
    MATCHED,
    /** It has no counterpart and needs none, like a deposit or a rejected payment. */
    EXPECTED,
    /** It is not finished, or a difference is so new that it may be normal delay. */
    PENDING,
    /** The evidence contradicts itself. */
    INCONCLUSIVE,
    /** Both services were asked, and what they say does not fit together. */
    DISCREPANCY
}
