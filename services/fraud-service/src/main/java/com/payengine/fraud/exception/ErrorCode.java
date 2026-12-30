package com.payengine.fraud.exception;

import org.springframework.http.HttpStatus;

/** Stable codes that clients can rely on, with the status and title each one is reported with. */
public enum ErrorCode {
    INVALID_FRAUD_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    INVALID_AMOUNT(HttpStatus.BAD_REQUEST, "Invalid amount"),
    UNSUPPORTED_CURRENCY(HttpStatus.BAD_REQUEST, "Unsupported currency"),
    INVALID_RULE_CONFIGURATION(HttpStatus.BAD_REQUEST, "Invalid rule configuration"),
    ASSESSMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Assessment not found"),
    ALERT_NOT_FOUND(HttpStatus.NOT_FOUND, "Alert not found"),
    RULE_NOT_FOUND(HttpStatus.NOT_FOUND, "Rule not found"),
    ASSESSMENT_CONFLICT(HttpStatus.CONFLICT, "Assessment conflict"),
    RULE_VERSION_CONFLICT(HttpStatus.CONFLICT, "Rule version conflict"),
    FRAUD_SERVICE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Fraud service busy");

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
