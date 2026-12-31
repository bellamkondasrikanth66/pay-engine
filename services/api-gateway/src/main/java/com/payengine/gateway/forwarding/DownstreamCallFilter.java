package com.payengine.gateway.forwarding;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.Duration;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.ApprovedEndpoint;
import com.payengine.gateway.route.ApprovedEndpoints;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.netty.internal.shaded.reactor.pool.PoolAcquireTimeoutException;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;

/**
 * Sends a request once and never again. If no response arrives, the client learns whether the
 * request may have had an effect. Only the client, which has the idempotency key, can then
 * repeat it safely, and the payment service finishes what it has started by itself.
 */
@Component
@Order(FilterOrder.DOWNSTREAM_CALL)
class DownstreamCallFilter implements GlobalFilter {

    private static final Logger log = LoggerFactory.getLogger(DownstreamCallFilter.class);

    private final DownstreamCircuits circuits;

    private final Duration openDuration;

    private final MeterRegistry metrics;

    DownstreamCallFilter(DownstreamCircuits circuits, GatewayProperties properties, MeterRegistry metrics) {
        this.circuits = circuits;
        this.openDuration = properties.circuitBreaker().openDuration();
        this.metrics = metrics;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ApprovedEndpoint endpoint = ApprovedEndpoints.required(exchange);
        return chain.filter(exchange)
                .onErrorMap(ex -> !(ex instanceof GatewayException), ex -> translate(ex, endpoint))
                .transformDeferred(CircuitBreakerOperator.of(circuits.get(endpoint.service())))
                .onErrorMap(CallNotPermittedException.class, ex -> {
                    exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER,
                            Long.toString(Math.max(1, openDuration.toSeconds())));
                    return failure(endpoint, "CIRCUIT_OPEN", GatewayError.SERVICE_UNAVAILABLE, ex);
                });
    }

    /** Only if it is certain that nothing was sent, a failure may say so. All others are ambiguous. */
    private GatewayException translate(Throwable ex, ApprovedEndpoint endpoint) {
        if (ex instanceof ResponseStatusException timeout && timeout.getStatusCode() == HttpStatus.GATEWAY_TIMEOUT) {
            return timeout.getCause() instanceof PoolAcquireTimeoutException
                    ? failure(endpoint, "UNAVAILABLE", GatewayError.SERVICE_UNAVAILABLE, ex)
                    : failure(endpoint, "TIMEOUT", GatewayError.GATEWAY_TIMEOUT, ex);
        }
        if (ex instanceof ConnectException || ex instanceof UnknownHostException
                || ex instanceof PoolAcquireTimeoutException) {
            return failure(endpoint, "UNAVAILABLE", GatewayError.SERVICE_UNAVAILABLE, ex);
        }
        return failure(endpoint, "CONNECTION_LOST", GatewayError.BAD_GATEWAY, ex);
    }

    private GatewayException failure(ApprovedEndpoint endpoint, String reason, GatewayError error, Throwable cause) {
        Counter.builder("payengine.gateway.downstream.failures").description("Requests that got no response")
                .tag("service", endpoint.service().name()).tag("reason", reason).register(metrics).increment();
        log.atWarn().addKeyValue("downstreamService", endpoint.service()).addKeyValue("reason", reason)
                .addKeyValue("cause", cause.getClass().getName()).log("No response from a service");
        return new GatewayException(error, explain(endpoint, error), cause);
    }

    private static String explain(ApprovedEndpoint endpoint, GatewayError error) {
        if (error == GatewayError.SERVICE_UNAVAILABLE) {
            return "The service cannot be reached, and the request was not sent to it. Try again later.";
        }
        if (endpoint.isReadOnly()) {
            return "The service did not answer. Try again later.";
        }
        String unknown = "The service received the request but did not answer in time. It may still carry it out. ";
        return unknown + (endpoint.isIdempotent()
                ? "Repeat the request with the same Idempotency-Key to learn the outcome. Never use a new key."
                : "Check whether it has taken effect before you repeat it.");
    }
}
