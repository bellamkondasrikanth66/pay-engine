package com.payengine.reconciliation.exception;

import org.springframework.http.HttpStatus;

/** Stable codes that clients can rely on, with the status and title each one is reported with. */
public enum ErrorCode {
    INVALID_RECONCILIATION_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "Run not found"),
    FINDING_NOT_FOUND(HttpStatus.NOT_FOUND, "Finding not found"),
    CASE_NOT_FOUND(HttpStatus.NOT_FOUND, "Case not found"),
    RUN_ALREADY_ACTIVE(HttpStatus.CONFLICT, "Run already active"),
    CASE_VERSION_CONFLICT(HttpStatus.CONFLICT, "Case version conflict"),
    CASE_STATUS_CONFLICT(HttpStatus.CONFLICT, "Case status conflict"),
    ACKNOWLEDGEMENT_NOT_ALLOWED(HttpStatus.CONFLICT, "Acknowledgement not allowed"),
    CLASSIFICATION_NOT_ALLOWED(HttpStatus.CONFLICT, "Classification not allowed"),
    TEST_EVIDENCE_MISSING(HttpStatus.CONFLICT, "Test evidence missing"),
    OPERATOR_ACTION_CONFLICT(HttpStatus.CONFLICT, "Operator action conflict"),
    VERIFICATION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Verification unavailable"),
    RECONCILIATION_SERVICE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Reconciliation service busy");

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
