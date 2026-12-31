package com.payengine.reconciliation.investigation;

public enum CaseStatus {
    OPEN,
    INVESTIGATING,
    /** The latest check that an operator asked for could not decide anything. */
    AWAITING_EVIDENCE,
    /** The services no longer show the difference. Nobody can set this by hand. */
    RESOLVED,
    /**
     * The difference is still there, but it has no effect on any balance and an operator accepted
     * it. The resolution tells why.
     */
    ACKNOWLEDGED_EXCEPTION;

    boolean isClosed() {
        return this == RESOLVED || this == ACKNOWLEDGED_EXCEPTION;
    }
}
