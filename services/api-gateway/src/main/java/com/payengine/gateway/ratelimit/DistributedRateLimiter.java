package com.payengine.gateway.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.redis.RedisCalls;
import com.payengine.gateway.redis.RedisCalls.Operation;
import reactor.core.publisher.Mono;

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

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TOKEN_BUCKET =
            RedisScript.of(new ClassPathResource("scripts/token-bucket.lua"), List.class);

    private final ReactiveStringRedisTemplate redis;

    private final GatewayProperties properties;

    private final RedisCalls calls;

    DistributedRateLimiter(ReactiveStringRedisTemplate redis, GatewayProperties properties, RedisCalls calls) {
        this.redis = redis;
        this.properties = properties;
        this.calls = calls;
    }

    /** Takes a token if there is one. Fails with an error if Redis does not answer in time. */
    Mono<RateLimitDecision> tryAcquire(RateCategory category, String client) {
        GatewayProperties.Quota quota = properties.rateLimits().get(category);
        List<String> arguments = List.of(Integer.toString(quota.requests()), Long.toString(quota.per().toMillis()),
                Integer.toString(quota.burst()));
        Mono<RateLimitDecision> decision = redis
                .execute(TOKEN_BUCKET, List.of(key(category, client)), arguments).next()
                .map(answer -> decide(quota, answer))
                .switchIfEmpty(Mono.error(() -> new IllegalStateException("Redis returned nothing")));
        return calls.protect(Operation.RATE_LIMIT, decision, GatewayError.RATE_LIMITER_UNAVAILABLE,
                "The request was not processed, because its quota cannot be checked at the moment. Try again later.");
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
}
