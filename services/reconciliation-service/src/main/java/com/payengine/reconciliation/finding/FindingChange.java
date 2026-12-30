package com.payengine.reconciliation.finding;

/** What a verification meant for a finding. */
public enum FindingChange {
    DETECTED,
    /** It had been resolved before. */
    REAPPEARED,
    /** It is still there, but its values or its severity are different now. */
    CHANGED,
    UNCHANGED,
    RESOLVED
}
