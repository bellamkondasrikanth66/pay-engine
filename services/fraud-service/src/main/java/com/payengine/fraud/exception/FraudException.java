package com.payengine.fraud.exception;

/** A request that is refused. The message is returned to the client. */
public class FraudException extends RuntimeException {

    private final ErrorCode code;

    public FraudException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
