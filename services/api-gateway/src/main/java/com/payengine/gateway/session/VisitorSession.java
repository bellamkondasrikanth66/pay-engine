package com.payengine.gateway.session;

import java.time.Instant;
import java.util.UUID;

/**
 * What the gateway knows about a visitor. The visitor's cookie contains only a random token.
 *
 * @param id         the hash of that token, so that Redis does not contain anything that opens a session
 * @param generation counts the workspaces of this visitor, because every reset replaces it
 * @param ready      whether the workspace has all of its records
 */
record VisitorSession(String id, UUID workspaceId, int generation, boolean ready, String csrfToken,
        Instant createdAt, Instant expiresAt, Instant endsAt) {

    VisitorSession with(DemoWorkspace workspace) {
        return new VisitorSession(id, workspace.id(), workspace.generation(),
                workspace.status() == DemoWorkspace.Status.READY, csrfToken, createdAt, workspace.expiresAt(),
                workspace.endsAt());
    }

    /** Whoever knows one of these could act as the visitor. */
    @Override
    public String toString() {
        return "VisitorSession[workspaceId=" + workspaceId + ", generation=" + generation + "]";
    }
}
