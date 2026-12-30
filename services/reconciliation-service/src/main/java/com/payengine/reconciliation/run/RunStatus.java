package com.payengine.reconciliation.run;

public enum RunStatus {
    /** No worker has started it yet. */
    REQUESTED,
    RUNNING,
    /** A service was not available. The run continues later where it stopped. */
    INTERRUPTED,
    /** Everything in its scope was examined, whatever the result. */
    COMPLETED,
    /** It gave up waiting for a service, so some records were not examined. */
    PARTIAL,
    /** An unexpected error ended it. */
    FAILED
}
