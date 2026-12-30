package com.payengine.operator;

import org.springframework.http.HttpStatus;

/** Why a request to an operator function was refused. The name is also the error code. */
enum AccessDenial {
    OPERATOR_MODE_DISABLED(HttpStatus.FORBIDDEN, "Operator mode disabled",
            "Operator functions are not enabled in this service."),
    OPERATOR_ACCESS_LOCAL_ONLY(HttpStatus.FORBIDDEN, "Local access only",
            "Operator functions can only be called directly from the computer that runs this service."),
    OPERATOR_CREDENTIALS_REQUIRED(HttpStatus.UNAUTHORIZED, "Operator credentials required",
            "Valid operator credentials are required."),
    /** Deliberately says no more than the case above. */
    OPERATOR_CREDENTIALS_INVALID(HttpStatus.UNAUTHORIZED, "Operator credentials required",
            "Valid operator credentials are required.");

    private final HttpStatus status;

    private final String title;

    private final String detail;

    AccessDenial(HttpStatus status, String title, String detail) {
        this.status = status;
        this.title = title;
        this.detail = detail;
    }

    HttpStatus status() {
        return status;
    }

    String title() {
        return title;
    }

    String detail() {
        return detail;
    }
}
