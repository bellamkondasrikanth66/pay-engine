package com.payengine.gateway.workspace;

import java.util.UUID;

import org.springframework.web.server.ServerWebExchange;

/** The workspace that the gateway has chosen for a request. Nothing in the request itself can name one. */
public final class RequestWorkspace {

    /** The same constant as in the services. It owns all records that do not belong to a visitor. */
    public static final UUID DEVELOPMENT = UUID.fromString("00000000-0000-0000-0000-00000000de00");

    private static final String ATTRIBUTE = RequestWorkspace.class.getName();

    private RequestWorkspace() {
    }

    public static void set(ServerWebExchange exchange, UUID workspaceId) {
        exchange.getAttributes().put(ATTRIBUTE, workspaceId);
    }

    /** @throws IllegalStateException if none was chosen, so that such a request can never be forwarded */
    public static UUID of(ServerWebExchange exchange) {
        UUID workspaceId = exchange.getAttribute(ATTRIBUTE);
        if (workspaceId == null) {
            throw new IllegalStateException("No workspace was chosen for this request");
        }
        return workspaceId;
    }
}
