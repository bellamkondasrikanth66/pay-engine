package com.payengine.payment.client;

/** What a call to another service proves. */
public enum CallOutcome {
    /** The service did what was asked and its answer is usable. */
    SUCCEEDED,
    /** The service answered that the requested record does not exist. */
    NOT_FOUND,
    /** A business rule does not allow the request. This request had no effect. */
    REJECTED,
    /** The service considers the request itself invalid, which is a defect. It had no effect. */
    INVALID_REQUEST,
    /** The ledger's records contradict the request. Repeating it cannot help. */
    CONFLICT,
    /** The service could not handle the request now. This request had no effect. */
    UNAVAILABLE,
    /** The request was sent, but nothing proves whether it took effect. */
    UNKNOWN
}
