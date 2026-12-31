package com.payengine.gateway.error;

/** Ends a request with an error response. The message is shown to the client. */
public class GatewayException extends RuntimeException {

    private final GatewayError error;

    public GatewayException(GatewayError error, String detail) {
        this(error, detail, null);
    }

    public GatewayException(GatewayError error, String detail, Throwable cause) {
        super(detail, cause);
        this.error = error;
    }

    public GatewayError error() {
        return error;
    }
}
