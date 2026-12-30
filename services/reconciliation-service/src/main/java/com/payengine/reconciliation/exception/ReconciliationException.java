package com.payengine.reconciliation.exception;

/** A request that is refused. The message is returned to the client. */
public class ReconciliationException extends RuntimeException {

    private final ErrorCode code;

    public ReconciliationException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
