package com.payengine.notification.exception;

/** A request that cannot be answered. The message is returned to the client. */
public class NotificationException extends RuntimeException {

    private final ErrorCode code;

    public NotificationException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
