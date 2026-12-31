package com.payengine.gateway.ratelimit;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.route.ApprovedEndpoints;
import com.payengine.gateway.workspace.RequestWorkspace;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** The gate before every service. Without a token, nothing is forwarded. */
@Component
@Order(FilterOrder.RATE_LIMIT)
class RateLimitFilter implements GlobalFilter {

    private final ClientRateLimits limits;

    RateLimitFilter(ClientRateLimits limits) {
        this.limits = limits;
    }

    /** Every visitor has quotas of their own, even if many share an address. */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        RateCategory category = ApprovedEndpoints.required(exchange).category();
        boolean visitor = !RequestWorkspace.of(exchange).equals(RequestWorkspace.DEVELOPMENT);
        Mono<Void> check = visitor
                ? limits.check(exchange, category, "workspace:" + RequestWorkspace.of(exchange))
                : limits.checkAddress(exchange, category);
        return check.then(Mono.defer(() -> chain.filter(exchange)));
    }
}
