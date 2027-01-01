package com.payengine.gateway.ratelimit;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.ApprovedEndpoints;
import com.payengine.gateway.workspace.RequestWorkspace;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Lets only so many requests in at the same time as a small server can handle. Everything beyond that is refused at
 * once instead of waiting, because requests that wait need memory and are often repeated by their senders.
 *
 * <p>A refused request was not sent to any service, so it certainly changed nothing. An accepted one is never given up
 * in favor of another. Quotas count over time and need Redis; this limit knows only this gateway and the moment.
 */
@Component
@Order(FilterOrder.CONCURRENCY)
class ConcurrencyLimitFilter implements GlobalFilter {

    private static final String RETRY_AFTER_SECONDS = "2";

    private final GatewayProperties.Concurrency limit;

    private final AtomicInteger active = new AtomicInteger();

    /** Only visitors with a request in progress, so it cannot grow without end. */
    private final ConcurrentMap<UUID, Integer> activeByWorkspace = new ConcurrentHashMap<>();

    ConcurrencyLimitFilter(GatewayProperties properties) {
        this.limit = properties.concurrency();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        boolean readOnly = ApprovedEndpoints.required(exchange).isReadOnly();
        UUID workspace = RequestWorkspace.of(exchange);
        return Mono.defer(() -> {
            if (!enterWorkspace(workspace)) {
                return refuse(exchange, GatewayError.RATE_LIMIT_EXCEEDED,
                        "Too many requests at the same time. Wait for the answers of the earlier ones.");
            }
            if (!enter(readOnly)) {
                leaveWorkspace(workspace);
                return refuse(exchange, GatewayError.OVERLOADED,
                        "PayEngine is very busy. The request was not processed. Try again in a moment.");
            }
            return chain.filter(exchange).doFinally(signal -> {
                active.decrementAndGet();
                leaveWorkspace(workspace);
            });
        });
    }

    /** Reading stops earlier than changing, so that a payment or its repetition still gets through. */
    private boolean enter(boolean readOnly) {
        int most = readOnly ? limit.total() - limit.reservedForChanges() : limit.total();
        int before = active.getAndUpdate(current -> current < most ? current + 1 : current);
        return before < most;
    }

    private boolean enterWorkspace(UUID workspace) {
        boolean[] entered = new boolean[1];
        activeByWorkspace.compute(workspace, (id, current) -> {
            int before = current == null ? 0 : current;
            entered[0] = before < limit.perWorkspace();
            return entered[0] ? before + 1 : current;
        });
        return entered[0];
    }

    private void leaveWorkspace(UUID workspace) {
        activeByWorkspace.computeIfPresent(workspace, (id, current) -> current == 1 ? null : current - 1);
    }

    private static Mono<Void> refuse(ServerWebExchange exchange, GatewayError error, String detail) {
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        return Mono.error(new GatewayException(error, detail));
    }
}
