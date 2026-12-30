package com.payengine.ledger.exception;

import org.springframework.http.HttpStatus;

/** Stable codes that clients can rely on, with the status and title each one is reported with. */
public enum ErrorCode {

    INVALID_AMOUNT(HttpStatus.BAD_REQUEST, "Invalid amount"),
    UNSUPPORTED_CURRENCY(HttpStatus.BAD_REQUEST, "Unsupported currency"),
    SAME_ACCOUNT_TRANSFER(HttpStatus.BAD_REQUEST, "Same account transfer"),

    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Account not found"),
    LEDGER_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Ledger account not found"),
    TRANSACTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Transaction not found"),

    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "Idempotency conflict"),
    DUPLICATE_REFERENCE(HttpStatus.CONFLICT, "Duplicate reference"),
    ALREADY_REVERSED(HttpStatus.CONFLICT, "Already reversed"),

    ACCOUNT_FROZEN(HttpStatus.UNPROCESSABLE_CONTENT, "Account frozen"),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds"),
    BALANCE_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_CONTENT, "Balance limit exceeded"),
    REVERSAL_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_CONTENT, "Reversal not allowed"),

    ACCOUNT_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Account service unavailable"),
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
