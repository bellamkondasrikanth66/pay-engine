package com.payengine.gateway.ratelimit;

import java.time.Duration;

import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import reactor.core.publisher.Mono;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Lets a request pass or ends it with an error, and tells the client about its quota. */
@Component
public class ClientRateLimits {

    private final DistributedRateLimiter limiter;

    private final ClientAddressResolver addresses;

    private final MeterRegistry metrics;

    ClientRateLimits(DistributedRateLimiter limiter, ClientAddressResolver addresses, MeterRegistry metrics) {
        this.limiter = limiter;
        this.addresses = addresses;
        this.metrics = metrics;
    }

    public Mono<Void> checkAddress(ServerWebExchange exchange, RateCategory category) {
        return check(exchange, category, addresses.resolve(exchange));
    }

    /** @param client a short value that the client cannot choose freely */
    public Mono<Void> check(ServerWebExchange exchange, RateCategory category, String client) {
        return limiter.tryAcquire(category, client).flatMap(decision -> {
            addHeaders(exchange.getResponse().getHeaders(), decision);
            return decision.allowed() ? Mono.empty() : Mono.error(exceeded(category, decision));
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
