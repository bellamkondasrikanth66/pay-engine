package com.payengine.reconciliation.finding;

/** Which findings are current. Nothing is ever deleted. */
public enum FindingStatus {
    CONFIRMED,
    /**
     * Still true, but an operator has confirmed that it has no effect on any balance. The category
     * tells why.
     */
    ACKNOWLEDGED,
    /** The services no longer show the difference. */
    RESOLVED
}
