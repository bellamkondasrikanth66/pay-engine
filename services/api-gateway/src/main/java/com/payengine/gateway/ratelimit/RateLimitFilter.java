package com.payengine.gateway.ratelimit;

import java.time.Duration;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.ApprovedEndpoints;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** The gate before every service. Without a token, nothing is forwarded. */
@Component
@Order(FilterOrder.RATE_LIMIT)
class RateLimitFilter implements GlobalFilter {

    private final DistributedRateLimiter limiter;

    private final ClientIdentityResolver clients;

    private final MeterRegistry metrics;

    RateLimitFilter(DistributedRateLimiter limiter, ClientIdentityResolver clients, MeterRegistry metrics) {
        this.limiter = limiter;
        this.clients = clients;
        this.metrics = metrics;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        RateCategory category = ApprovedEndpoints.required(exchange).category();
        return limiter.tryAcquire(category, clients.resolve(exchange)).flatMap(decision -> {
            addHeaders(exchange.getResponse().getHeaders(), decision);
            return decision.allowed() ? chain.filter(exchange) : Mono.error(exceeded(category, decision));
        });
    }

    private static void addHeaders(HttpHeaders headers, RateLimitDecision decision) {
        headers.set("X-RateLimit-Limit", Integer.toString(decision.burst()));
        headers.set("X-RateLimit-Remaining", Long.toString(decision.remaining()));
        headers.set("X-RateLimit-Reset", Long.toString(inSeconds(decision.fullIn())));
        if (!decision.allowed()) {
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(inSeconds(decision.availableIn())));
        }
    }

    private GatewayException exceeded(RateCategory category, RateLimitDecision decision) {
        Counter.builder("payengine.gateway.rate.limited").description("Requests refused because of a quota")
                .tag("category", category.name()).register(metrics).increment();
        return new GatewayException(GatewayError.RATE_LIMIT_EXCEEDED, "Too many requests of this kind. Try again in "
                + inSeconds(decision.availableIn()) + " seconds.");
    }

    /** Rounded up, so that a client that waits this long is never too early. */
    private static long inSeconds(Duration duration) {
        return Math.ceilDiv(duration.toMillis(), 1000L);
    }
}
