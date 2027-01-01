package com.payengine.gateway.redis;

import java.time.Duration;
import java.util.Properties;

import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.Tags;

import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis refuses to write when its memory is full, so somebody should know before that. */
@Component
class RedisState {

    private static final Duration PATIENCE = Duration.ofSeconds(2);

    RedisState(SampledGauges gauges, ReactiveStringRedisTemplate redis) {
        gauges.from(() -> read(redis))
                .gauge("payengine.redis.available", "1 if Redis answers and otherwise 0",
                        state -> state.available() ? 1 : 0)
                .gauge("payengine.redis.memory.used", "Memory that Redis uses for data", "bytes", Tags.empty(),
                        State::used)
                .gauge("payengine.redis.memory.limit", "From here on, Redis refuses to write", "bytes", Tags.empty(),
                        State::limit)
                .gauge("payengine.redis.clients", "Open connections, of all gateways together", State::clients);
    }

    private static State read(ReactiveRedisTemplate<String, String> redis) {
        try {
            Properties info = redis.execute(connection -> connection.serverCommands().info()).next().block(PATIENCE);
            return new State(true, number(info, "used_memory"), number(info, "maxmemory"),
                    number(info, "connected_clients"));
        }
        catch (RuntimeException ex) {
            return new State(false, null, null, null);
        }
    }

    private static Long number(Properties info, String name) {
        String value = info == null ? null : info.getProperty(name);
        return value == null ? null : Long.valueOf(value);
    }

    /** What is not known is null. */
    private record State(boolean available, Long used, Long limit, Long clients) {
    }
}
