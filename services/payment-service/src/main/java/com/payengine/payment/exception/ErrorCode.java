package com.payengine.payment.exception;

import org.springframework.http.HttpStatus;

/** Stable codes that clients can rely on, with the status and title each one is reported with. */
public enum ErrorCode {
    INVALID_PAYMENT_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    INVALID_AMOUNT(HttpStatus.BAD_REQUEST, "Invalid amount"),
    UNSUPPORTED_CURRENCY(HttpStatus.BAD_REQUEST, "Unsupported currency"),
    SAME_ACCOUNT_TRANSFER(HttpStatus.BAD_REQUEST, "Same account transfer"),
    CONTROLLED_FAILURE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Controlled failure not allowed"),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Payment not found"),
    REFUND_NOT_FOUND(HttpStatus.NOT_FOUND, "Refund not found"),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "Idempotency conflict"),
    INVALID_PAYMENT_STATE(HttpStatus.CONFLICT, "Invalid payment state"),
    REFUND_IN_PROGRESS(HttpStatus.CONFLICT, "Refund in progress"),
    ALREADY_REFUNDED(HttpStatus.CONFLICT, "Already refunded"),
    REFUND_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_CONTENT, "Refund not allowed"),

    // Reasons why an operator's action was refused.
    REVIEW_NOT_PENDING(HttpStatus.CONFLICT, "Review not pending"),
    APPROVAL_NOT_ALLOWED(HttpStatus.CONFLICT, "Approval not allowed"),
    ASSESSMENT_REQUIRED(HttpStatus.CONFLICT, "Assessment required"),
    ASSESSMENT_EXISTS(HttpStatus.CONFLICT, "Assessment exists"),
    OPERATOR_ACTION_CONFLICT(HttpStatus.CONFLICT, "Operator action conflict"),

    // Reasons why a recorded payment or refund was rejected or failed.
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Account not found"),
    LEDGER_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Ledger account not found"),
    ACCOUNT_FROZEN(HttpStatus.UNPROCESSABLE_CONTENT, "Account frozen"),
    CURRENCY_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "Currency mismatch"),
    /** Says deliberately little: the reason is for the operators and not for the payer. */
    PAYMENT_DECLINED(HttpStatus.UNPROCESSABLE_CONTENT, "Payment declined"),
    REVIEW_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT, "Payment declined"),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds"),
    BALANCE_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_CONTENT, "Balance limit exceeded"),
    LEDGER_REQUEST_INVALID(HttpStatus.BAD_GATEWAY, "Ledger request invalid"),
    ACCOUNT_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Account service unavailable"),
    LEDGER_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Ledger service unavailable"),
    LEDGER_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Ledger busy");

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
