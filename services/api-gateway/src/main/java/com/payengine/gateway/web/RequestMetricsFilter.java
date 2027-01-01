package com.payengine.gateway.web;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.route.ApprovedEndpoint;
import com.payengine.gateway.route.ApprovedEndpoints;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

/**
 * Counts, times and logs every request. Labels and log entries contain neither headers nor
 * query parameters nor bodies, and labels no path either.
 */
@Component
@Order(FilterOrder.METRICS)
class RequestMetricsFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestMetricsFilter.class);

    private final MeterRegistry metrics;

    private final AtomicInteger active;

    RequestMetricsFilter(MeterRegistry metrics) {
        this.metrics = metrics;
        this.active = metrics.gauge("payengine.gateway.requests.active", new AtomicInteger());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // Balances and payments must never be shown from a cache.
        HttpHeaders headers = exchange.getResponse().getHeaders();
        headers.setCacheControl("no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        if (exchange.getRequest().getURI().getRawPath().startsWith("/actuator")) {
            return chain.filter(exchange);
        }
        long start = System.nanoTime();
        active.incrementAndGet();
        return chain.filter(exchange).doFinally(signal -> {
            active.decrementAndGet();
            record(exchange, signal, Duration.ofNanos(System.nanoTime() - start));
        });
    }

    private void record(ServerWebExchange exchange, SignalType signal, Duration duration) {
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        String outcome = signal == SignalType.CANCEL ? "CANCELLED"
                : status == null ? "200" : Integer.toString(status.value());
        String category = ApprovedEndpoints.of(exchange).map(ApprovedEndpoint::category).map(Enum::name)
                .orElse("NONE");
        Timer.builder("payengine.gateway.requests").description("All requests and how long they took")
                .tag("category", category).tag("status", outcome).register(metrics).record(duration);
        ServerHttpRequest request = exchange.getRequest();
        log.atInfo().addKeyValue("method", request.getMethod()).addKeyValue("path", request.getURI().getRawPath())
                .addKeyValue("status", outcome).addKeyValue("durationMs", duration.toMillis())
                .log("Request handled");
    }
}
