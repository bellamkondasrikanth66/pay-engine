package com.payengine.gateway.error;

import org.springframework.http.HttpStatus;

/** Stable codes of errors that come from the gateway itself and not from a service. */
public enum GatewayError {
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    /** There was never a session, or it has ended. */
    SESSION_REQUIRED(HttpStatus.UNAUTHORIZED, "Session required"),
    CSRF_TOKEN_INVALID(HttpStatus.FORBIDDEN, "Invalid CSRF token"),
    /** The key of this launch belongs to a workspace that cannot be entered any more. */
    LAUNCH_OUTDATED(HttpStatus.CONFLICT, "Launch outdated"),
    WORKSPACE_NOT_READY(HttpStatus.CONFLICT, "Workspace not ready"),
    /** The demo was reset, so the request is about records that the visitor does not see any more. */
    WORKSPACE_REPLACED(HttpStatus.CONFLICT, "Workspace replaced"),
    ENDPOINT_NOT_AVAILABLE(HttpStatus.NOT_FOUND, "Endpoint not available"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
    REQUEST_TIMEOUT(HttpStatus.REQUEST_TIMEOUT, "Request timeout"),
    CONTENT_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "Content too large"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error"),
    /** The connection broke after the request was sent. */
    BAD_GATEWAY(HttpStatus.BAD_GATEWAY, "Connection to service lost"),
    /** The request was not sent, because the service cannot be reached. */
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Service unavailable"),
    /** The request was not sent, because too many others are in progress. */
    OVERLOADED(HttpStatus.SERVICE_UNAVAILABLE, "Too busy"),
    /** The request was not sent, because its quota could not be checked. */
    RATE_LIMITER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Rate limiter unavailable"),
    /** The request was not processed, because nobody can say who sent it. */
    SESSION_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Sessions unavailable"),
    DEMO_CAPACITY_REACHED(HttpStatus.SERVICE_UNAVAILABLE, "All demo workspaces are in use"),
    GATEWAY_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Service did not answer in time");

    private final HttpStatus status;

    private final String title;

    GatewayError(HttpStatus status, String title) {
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
