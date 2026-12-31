package com.payengine.reconciliation.finding;

/**
 * What a finding means for the money. Every finding has exactly one category, which the
 * database derives from its type and status.
 */
public enum FindingCategory {
    /** Both services were asked, and what they say does not fit together. */
    FINANCIAL_DISCREPANCY,
    /** The evidence is missing or contradicts itself. This may or may not be about real money. */
    INCONCLUSIVE,
    /** An operator accepted a transaction that the ledger itself has undone completely. */
    HISTORICAL_EXCEPTION,
    /** Neither service knows the transaction, and the report of a test run proves that a test posted it. */
    VERIFIED_TEST_ARTIFACT,
    /** The services no longer show the difference. */
    RESOLVED
}
