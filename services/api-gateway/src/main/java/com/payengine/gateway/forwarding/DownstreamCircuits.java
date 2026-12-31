package com.payengine.gateway.forwarding;

import java.util.EnumMap;
import java.util.Map;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.DownstreamService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * One circuit breaker for each service, so that a failing one does not affect the others. Only a
 * missing response counts as a failure. A service that answers, even with an error, is
 * reachable, and most of its errors are ordinary rejections.
 */
@Component
class DownstreamCircuits {

    private static final Logger log = LoggerFactory.getLogger(DownstreamCircuits.class);

    private final Map<DownstreamService, CircuitBreaker> circuits = new EnumMap<>(DownstreamService.class);

    DownstreamCircuits(GatewayProperties properties, MeterRegistry metrics) {
        GatewayProperties.CircuitBreaker settings = properties.circuitBreaker();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.calls())
                .minimumNumberOfCalls(settings.minimumCalls())
                .failureRateThreshold(settings.failureRate())
                .waitDurationInOpenState(settings.openDuration())
                .permittedNumberOfCallsInHalfOpenState(settings.trialCalls())
                .recordExceptions(GatewayException.class)
                .build();
        for (DownstreamService service : DownstreamService.values()) {
            Counter opened = Counter.builder("payengine.gateway.circuit.opened")
                    .description("How often requests to a service were suspended").tag("service", service.name())
                    .register(metrics);
            CircuitBreaker circuit = CircuitBreaker.of(service.name(), config);
            circuit.getEventPublisher().onStateTransition(event -> {
                State state = event.getStateTransition().getToState();
                log.atWarn().addKeyValue("downstreamService", service).addKeyValue("state", state).log("Circuit changed");
                if (state == State.OPEN) {
                    opened.increment();
                }
            });
            circuits.put(service, circuit);
        }
    }

    CircuitBreaker get(DownstreamService service) {
        return circuits.get(service);
    }
}
