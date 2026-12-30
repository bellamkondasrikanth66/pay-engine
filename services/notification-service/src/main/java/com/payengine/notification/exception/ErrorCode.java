package com.payengine.notification.exception;

import org.springframework.http.HttpStatus;

/** Stable codes that clients can rely on, with the status and title each one is reported with. */
public enum ErrorCode {
    INVALID_NOTIFICATION_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Notification not found");

    private final HttpStatus status;

    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
