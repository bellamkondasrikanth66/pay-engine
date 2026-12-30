package com.payengine.reconciliation.run;

/** What a run examines. */
public enum RunType {
    /** Everything both services have. Also notices records that a service no longer returns. */
    FULL,
    /** What changed since the latest complete run, with some overlap. */
    INCREMENTAL
}
