package com.payengine.account.demo;

import org.springframework.http.HttpStatus;

/** A request about a demo workspace that cannot be fulfilled. The message can be shown to the visitor. */
public class DemoWorkspaceException extends RuntimeException {

    private final HttpStatus status;

    private final String code;

    private DemoWorkspaceException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static DemoWorkspaceException capacityReached() {
        return new DemoWorkspaceException(HttpStatus.SERVICE_UNAVAILABLE, "DEMO_CAPACITY_REACHED",
                "All demo workspaces are currently in use. Please try again shortly.");
    }

    static DemoWorkspaceException ended() {
        return new DemoWorkspaceException(HttpStatus.CONFLICT, "WORKSPACE_ENDED", "This demo workspace has ended.");
    }

    static DemoWorkspaceException launchOutdated() {
        return new DemoWorkspaceException(HttpStatus.CONFLICT, "LAUNCH_OUTDATED",
                "This launch was used before. Launch the demo again.");
    }

    static DemoWorkspaceException notFound() {
        return new DemoWorkspaceException(HttpStatus.NOT_FOUND, "WORKSPACE_NOT_FOUND",
                "There is no such demo workspace.");
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
