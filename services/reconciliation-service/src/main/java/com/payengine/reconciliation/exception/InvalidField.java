package com.payengine.reconciliation.exception;

/** One rejected request field, as listed in the {@code errors} of an error response. */
public record InvalidField(String field, String message) {
}
