package com.payengine.gateway.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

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
 * Sessions that all gateways share through Redis, which also ends them. Without an answer from
 * Redis, nobody has a session and every request fails.
 */
@Component
class SessionStore {

    static final String KEY_PREFIX = "payengine:session:";

    private static final Logger log = LoggerFactory.getLogger(SessionStore.class);

    private static final List<Object> FIELDS =
            List.of("workspace", "generation", "ready", "csrf", "created", "expires", "ends");

    private static final RedisScript<Long> STORE =
            RedisScript.of(new ClassPathResource("scripts/store-session.lua"), Long.class);

    private final ReactiveStringRedisTemplate redis;

    private final GatewayProperties properties;

    private final Counter failures;

    SessionStore(ReactiveStringRedisTemplate redis, GatewayProperties properties, MeterRegistry metrics) {
        this.redis = redis;
        this.properties = properties;
        this.failures = Counter.builder("payengine.gateway.redis.failures")
                .description("Requests refused because Redis did not answer").register(metrics);
    }

    /** Empty if there is no such session or if it has ended. */
    Mono<VisitorSession> find(String id) {
        return redis.<String, String>opsForHash().multiGet(KEY_PREFIX + id, FIELDS.stream().map(String.class::cast).toList())
                .filter(values -> !values.contains(null))
                .map(values -> read(id, values))
                .filter(session -> session.expiresAt().isAfter(Instant.now()))
                .transform(this::protect);
    }

    Mono<Void> create(VisitorSession session) {
        return store(session, "").then();
    }

    /**
     * @param generation what the change is based on
     * @return false if the session has ended or was reset since
     */
    Mono<Boolean> update(VisitorSession session, int generation) {
        return store(session, Integer.toString(generation));
    }

    Mono<Void> delete(String id) {
        return redis.delete(KEY_PREFIX + id).then().transform(this::protect);
    }

    private Mono<Boolean> store(VisitorSession session, String expectedGeneration) {
        List<String> arguments = new ArrayList<>(List.of(expectedGeneration,
                Long.toString(session.expiresAt().toEpochMilli())));
        arguments.addAll(List.of(
                "workspace", session.workspaceId().toString(),
                "generation", Integer.toString(session.generation()),
                "ready", Boolean.toString(session.ready()),
                "csrf", session.csrfToken(),
                "created", Long.toString(session.createdAt().toEpochMilli()),
                "ends", Long.toString(session.endsAt().toEpochMilli())));
        return redis.execute(STORE, List.of(KEY_PREFIX + session.id()), arguments).next()
                .map(stored -> stored == 1).transform(this::protect);
    }

    private static VisitorSession read(String id, List<String> values) {
        Function<Integer, Instant> time = index -> Instant.ofEpochMilli(Long.parseLong(values.get(index)));
        return new VisitorSession(id, UUID.fromString(values.get(0)), Integer.parseInt(values.get(1)),
                Boolean.parseBoolean(values.get(2)), values.get(3), time.apply(4), time.apply(5), time.apply(6));
    }

    private <T> Mono<T> protect(Mono<T> call) {
        // Opening the first connection blocks, which must not happen on a thread that serves requests.
        return call.subscribeOn(Schedulers.boundedElastic())
                .timeout(properties.rateLimiterTimeout())
                .onErrorMap(this::unavailable);
    }

    private GatewayException unavailable(Throwable ex) {
        failures.increment();
        // The type says enough. A message could contain the address or the key.
        log.atWarn().addKeyValue("reason", ex.getClass().getSimpleName()).log("Session store unavailable");
        return new GatewayException(GatewayError.SESSION_STORE_UNAVAILABLE, "The request was not processed, because "
                + "the session cannot be checked at the moment. Try again later.", ex);
    }
}
