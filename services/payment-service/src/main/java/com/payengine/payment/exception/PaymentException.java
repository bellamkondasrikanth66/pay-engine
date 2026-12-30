package com.payengine.payment.exception;

/** A request that was refused before it created anything. The message is returned to the client. */
public class PaymentException extends RuntimeException {

    private final ErrorCode code;

    public PaymentException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
