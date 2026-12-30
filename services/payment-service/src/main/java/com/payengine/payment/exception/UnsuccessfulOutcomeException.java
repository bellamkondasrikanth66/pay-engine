package com.payengine.payment.exception;

import java.net.URI;

/**
 * Reports a payment or refund that was recorded but ended without moving money. The error
 * response contains the recorded resource, so the client does not need to fetch it.
 */
public class UnsuccessfulOutcomeException extends RuntimeException {

    private final ErrorCode code;

    private final String resourceName;

    private final transient Object resource;

    private final URI location;

    private final boolean replayed;

    public UnsuccessfulOutcomeException(String failureCode, String failureReason, String resourceName,
            Object resource, URI location, boolean replayed) {
        super(failureReason);
        this.code = ErrorCode.valueOf(failureCode);
        this.resourceName = resourceName;
        this.resource = resource;
        this.location = location;
        this.replayed = replayed;
    }

    public ErrorCode code() {
        return code;
    }

    public String resourceName() {
        return resourceName;
    }

    public Object resource() {
        return resource;
    }

    public URI location() {
        return location;
    }

    public boolean replayed() {
        return replayed;
    }
}
