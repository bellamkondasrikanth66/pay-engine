package com.payengine.reconciliation.event;

/** Why an event was dead-lettered. */
enum FailureReason {
    MALFORMED_JSON,
    INVALID_EVENT,
    UNSUPPORTED_SCHEMA_VERSION,
    /** This service has never heard of the workspace. The event is not assigned to any other one. */
    UNKNOWN_WORKSPACE,
    /** The event looks valid, but handling it failed repeatedly. */
    PROCESSING_FAILED;

    static FailureReason of(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InvalidEventException invalid) {
                return invalid.reason();
            }
        }
        return PROCESSING_FAILED;
    }
}
