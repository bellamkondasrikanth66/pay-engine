package com.payengine.workspace.access;

/** A request that only the limits of the demo stand in the way of. The message is shown to the visitor. */
public class DemoLimitException extends RuntimeException {

    public static final String REACHED = "DEMO_LIMIT_REACHED";

    static final String ENDED = "WORKSPACE_ENDED";

    private final String code;

    public DemoLimitException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
