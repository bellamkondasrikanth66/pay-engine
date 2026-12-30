package com.payengine.payment.idempotency;

/** Requests that need an idempotency key. The name is part of each request's fingerprint. */
public enum ClientOperation {
    PAYMENT,
    REFUND
}
