package com.payengine.gateway.workspace;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Every request belongs to the development workspace, where that is allowed. */
@Component
@Order(FilterOrder.WORKSPACE)
class WorkspaceFilter implements GlobalFilter {

    private final boolean localDevelopment;

    WorkspaceFilter(GatewayProperties properties) {
        this.localDevelopment = properties.localDevelopment();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!localDevelopment) {
            return Mono.error(new GatewayException(GatewayError.SESSION_REQUIRED, "There is no active session."));
        }
        RequestWorkspace.set(exchange, RequestWorkspace.DEVELOPMENT);
        return chain.filter(exchange);
    }
}
