package com.payengine.gateway.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Token buckets that all gateways share through Redis.
 *
 * <p>Spring Cloud Gateway has a limiter too, but it admits every request while Redis is unavailable
 * and cannot say how long a client has to wait. This one never admits a request without an
 * answer from Redis.
 */
@Component
class DistributedRateLimiter {

    static final String KEY_PREFIX = "payengine:rate-limit:";

    private static final Logger log = LoggerFactory.getLogger(DistributedRateLimiter.class);

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TOKEN_BUCKET =
            RedisScript.of(new ClassPathResource("scripts/token-bucket.lua"), List.class);

    private final ReactiveStringRedisTemplate redis;

    private final GatewayProperties properties;

    private final Counter failures;

    DistributedRateLimiter(ReactiveStringRedisTemplate redis, GatewayProperties properties, MeterRegistry metrics) {
        this.redis = redis;
        this.properties = properties;
        this.failures = Counter.builder("payengine.gateway.redis.failures")
                .description("Requests refused because Redis did not answer").register(metrics);
    }

    /** Takes a token if there is one. Fails with an error if Redis does not answer in time. */
    Mono<RateLimitDecision> tryAcquire(RateCategory category, String client) {
        GatewayProperties.Quota quota = properties.rateLimits().get(category);
        List<String> arguments = List.of(Integer.toString(quota.requests()), Long.toString(quota.per().toMillis()),
                Integer.toString(quota.burst()));
        return redis.execute(TOKEN_BUCKET, List.of(key(category, client)), arguments).next()
                // Opening the first connection blocks, which must not happen on a thread that serves requests.
                .subscribeOn(Schedulers.boundedElastic())
                .timeout(properties.rateLimiterTimeout())
                .map(answer -> decide(quota, answer))
                .switchIfEmpty(Mono.error(() -> new IllegalStateException("Redis returned nothing")))
                .onErrorMap(this::unavailable);
    }

    static String key(RateCategory category, String client) {
        return KEY_PREFIX + category.name().toLowerCase(Locale.ROOT) + ":" + client;
    }

    private static RateLimitDecision decide(GatewayProperties.Quota quota, List<?> answer) {
        return new RateLimitDecision(number(answer, 0) == 1, quota.burst(), number(answer, 1),
                Duration.ofMillis(number(answer, 2)), Duration.ofMillis(number(answer, 3)));
    }

    private static long number(List<?> answer, int index) {
        return ((Number) answer.get(index)).longValue();
    }

    private GatewayException unavailable(Throwable ex) {
        failures.increment();
        // The type says enough. A message could contain the address or the key.
        log.atWarn().addKeyValue("reason", ex.getClass().getSimpleName()).log("Rate limiter unavailable");
        return new GatewayException(GatewayError.RATE_LIMITER_UNAVAILABLE, "The request was not processed, because "
                + "its quota cannot be checked at the moment. Try again later.", ex);
    }
}
