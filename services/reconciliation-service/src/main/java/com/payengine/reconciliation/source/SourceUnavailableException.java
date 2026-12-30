package com.payengine.reconciliation.source;

/**
 * A service did not answer, or not in a usable way. That says nothing about its records, so
 * it must never be treated like a missing one.
 */
public class SourceUnavailableException extends RuntimeException {

    private final SourceService service;

    SourceUnavailableException(SourceService service, String reason, Throwable cause) {
        super(service + " " + reason, cause);
        this.service = service;
    }

    public SourceService service() {
        return service;
    }
}
