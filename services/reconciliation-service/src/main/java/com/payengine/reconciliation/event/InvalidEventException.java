package com.payengine.reconciliation.event;

/** An event that will never be accepted, however often it is delivered. */
class InvalidEventException extends RuntimeException {

    private final FailureReason reason;

    /** @param message must not contain values from the event, because it is logged */
    InvalidEventException(FailureReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    FailureReason reason() {
        return reason;
    }
}
