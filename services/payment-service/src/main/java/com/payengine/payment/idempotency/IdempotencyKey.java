package com.payengine.payment.idempotency;

/** Spring converts the request header to this type and reports an invalid value as a 400. */
public record IdempotencyKey(String value) {

    public static final String HEADER = "Idempotency-Key";

    /** Tells the client whether the response comes from an earlier request with the same key. */
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    public IdempotencyKey {
        if (value == null || !value.matches("[\\x21-\\x7E]{1,255}")) {
            throw new IllegalArgumentException("The key must be 1 to 255 visible ASCII characters");
        }
    }
}
