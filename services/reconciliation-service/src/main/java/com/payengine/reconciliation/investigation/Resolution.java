package com.payengine.reconciliation.investigation;

/** Why a case is closed. */
public enum Resolution {
    /** Both services were asked and tell the same story now. */
    EVIDENCE_CONSISTENT,
    /** The ledger itself has undone the transaction completely. */
    NO_FINANCIAL_EFFECT
}
