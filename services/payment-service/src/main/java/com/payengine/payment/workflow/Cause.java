package com.payengine.payment.workflow;

import java.time.Instant;

import com.payengine.payment.correlation.CorrelationId;

/**
 * When and why a status changed.
 *
 * @param code a stable reason, or null for ordinary progress
 */
public record Cause(Instant at, String correlationId, String code, String description) {

    public static Cause of(Instant at, String description) {
        return of(at, null, description);
    }

    public static Cause of(Instant at, String code, String description) {
        return new Cause(at, CorrelationId.current(), code, description);
    }
}
