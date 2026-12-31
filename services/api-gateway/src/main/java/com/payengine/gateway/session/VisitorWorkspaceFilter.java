package com.payengine.gateway.session;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.ApprovedEndpoints;
import com.payengine.gateway.workspace.RequestWorkspace;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Decides which workspace a request belongs to. The session alone names it, and never the request. */
@Component
@Order(FilterOrder.WORKSPACE)
class VisitorWorkspaceFilter implements GlobalFilter {

    /** Which of the visitor's workspaces a page shows. It may not have noticed a reset in another tab. */
    static final String GENERATION = "X-Workspace-Generation";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.getPrincipal().switchIfEmpty(Mono.error(() -> new GatewayException(
                GatewayError.SESSION_REQUIRED, "There is no active session."))).flatMap(user -> {
                    if (user instanceof VisitorAuthentication visitor) {
                        check(exchange, visitor.session());
                        RequestWorkspace.set(exchange, visitor.session().workspaceId());
                    }
                    else {
                        // Spring Security admits nobody else than visitors and developers.
                        RequestWorkspace.set(exchange, RequestWorkspace.DEVELOPMENT);
                    }
                    return chain.filter(exchange);
                });
    }

    private static void check(ServerWebExchange exchange, VisitorSession session) {
        String generation = exchange.getRequest().getHeaders().getFirst(GENERATION);
        boolean optional = generation == null && ApprovedEndpoints.required(exchange).isReadOnly();
        if (!optional && !Integer.toString(session.generation()).equals(generation)) {
            throw new GatewayException(GatewayError.WORKSPACE_REPLACED,
                    "The request does not belong to the current demo workspace. Load the session again.");
        }
        if (!session.ready()) {
            throw new GatewayException(GatewayError.WORKSPACE_NOT_READY, "The demo workspace is still being prepared.");
        }
    }
}
