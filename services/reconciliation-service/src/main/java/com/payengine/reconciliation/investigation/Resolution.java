package com.payengine.reconciliation.investigation;

/** Why a case is closed. */
public enum Resolution {
    /** Both services were asked and tell the same story now. */
    EVIDENCE_CONSISTENT,
    /** The ledger itself has undone the transaction completely. */
    NO_FINANCIAL_EFFECT,
    /** A test posted it, as the report of that test run proves, and neither service knows it. */
    VERIFIED_TEST_ARTIFACT
}
