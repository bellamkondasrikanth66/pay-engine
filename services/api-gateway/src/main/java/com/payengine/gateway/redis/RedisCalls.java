package com.payengine.gateway.redis;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;

/** What all calls to Redis have in common: a time limit, a measurement, and no answer without Redis. */
@Component
public class RedisCalls {

    private static final Logger log = LoggerFactory.getLogger(RedisCalls.class);

    private final Duration timeout;

    private final MeterRegistry metrics;

    private final Counter failures;

    RedisCalls(GatewayProperties properties, MeterRegistry metrics) {
        this.timeout = properties.rateLimiterTimeout();
        this.metrics = metrics;
        this.failures = Counter.builder("payengine.gateway.redis.failures")
                .description("Requests refused because Redis did not answer").register(metrics);
    }

    /**
     * @param error  what the client gets if Redis does not answer in time
     * @param detail explains it, without a word about Redis
     */
    public <T> Mono<T> protect(Operation operation, Mono<T> call, GatewayError error, String detail) {
        return Mono.defer(() -> {
            long start = System.nanoTime();
            // Opening the first connection blocks, which must not happen on a thread that serves requests.
            return call.subscribeOn(Schedulers.boundedElastic())
                    .timeout(timeout)
                    .doOnSuccess(answer -> measure(operation, "ANSWERED", start))
                    .doOnError(ex -> measure(operation, isTimeout(ex) ? "TIMEOUT" : "FAILED", start))
                    .onErrorMap(ex -> unavailable(operation, error, detail, ex));
        });
    }

    private void measure(Operation operation, String outcome, long start) {
        Timer.builder("payengine.redis.operations")
                .description("Calls to Redis as requests experience them, including the wait for a thread")
                .tag("operation", operation.name()).tag("outcome", outcome).register(metrics)
                .record(Duration.ofNanos(System.nanoTime() - start));
    }

    private GatewayException unavailable(Operation operation, GatewayError error, String detail, Throwable ex) {
        failures.increment();
        // The type says enough. A message could contain the address or the key.
        log.atWarn().addKeyValue("operation", operation).addKeyValue("reason", ex.getClass().getSimpleName())
                .log("Redis did not answer");
        return new GatewayException(error, detail, ex);
    }

    private static boolean isTimeout(Throwable ex) {
        return ex instanceof TimeoutException || ex instanceof QueryTimeoutException;
    }

    public enum Operation {
        RATE_LIMIT,
        SESSION_READ,
        SESSION_WRITE
    }
}
