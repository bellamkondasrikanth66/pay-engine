package com.payengine.gateway.ratelimit;

import java.time.Duration;
import java.util.List;

import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

/** Has a Redis of its own, which it stops and freezes. */
class RedisOutageIT {

    private TestRedis redis;

    private Downstream downstream;

    @BeforeEach
    void start() {
        redis = new TestRedis();
        downstream = Downstream.shared();
    }

    @AfterEach
    void stop() {
        redis.close();
    }

    @Test
    void nothingIsForwardedWithoutRedisAndEverythingWorksAfterItsReturn() {
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            assertThat(gateway.pay("before").status()).isEqualTo(200);
            assertThat(gateway.get("/actuator/health/readiness").status()).isEqualTo(200);
            downstream.reset();
            redis.stop();

            Response refused = gateway.pay("during").assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
            assertThat(refused.<String>json("$.outcome")).isEqualTo("NOT_PERFORMED");
            gateway.get("/api/v1/payments/" + ID).assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
            gateway.get("/api/v1/reconciliation/summary").assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
            gateway.send("PATCH", "/api/v1/notifications/" + ID + "/read", null)
                    .assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
            assertThat(downstream.requests()).isEmpty();
            assertThat(gateway.metric("payengine.gateway.redis.failures")).isEqualTo(4);
            gateway.bean(SampledGauges.class).sample();
            assertThat(gateway.bean(MeterRegistry.class).get("payengine.redis.available").gauge().value()).isZero();
            assertThat(gateway.bean(MeterRegistry.class).get("payengine.redis.memory.used").gauge().value())
                    .as("unknown, and not zero").isNaN();
            assertThat(gateway.get("/actuator/health/readiness").status()).isEqualTo(503);
            assertThat(gateway.get("/actuator/health/liveness").status()).as("a restart would not help")
                    .isEqualTo(200);

            redis.start();

            Awaitility.await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(gateway.pay("after").status()).isEqualTo(200));
            assertThat(gateway.get("/actuator/health/readiness").status()).isEqualTo(200);
        }
    }

    /** The first call to Redis is the slowest one. It must not happen at the expense of a visitor. */
    @Test
    void redisIsAskedBeforeTheGatewayIsReady() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, TestGateway.quota("general-read", 5))) {
            assertThat(gateway.bean(ReactiveStringRedisTemplate.class).<String, String>opsForHash()
                    .multiGet(DistributedRateLimiter.key(RateCategory.GENERAL_READ, "warm-up"),
                            List.of("level", "updated"))
                    .block()).doesNotContainNull();
            assertThat(gateway.metric("payengine.redis.operations")).as("it is no request").isZero();
        }
    }

    @Test
    void gatewayStartsWithoutRedisAndBecomesReadyWithIt() {
        redis.stop();
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            assertThat(gateway.get("/actuator/health/readiness").status()).isEqualTo(503);
            gateway.pay("too early").assertProblem(503, "RATE_LIMITER_UNAVAILABLE");

            redis.start();

            Awaitility.await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(gateway.pay("later").status()).isEqualTo(200));
        }
    }

    /** A session cannot be checked either, and nobody becomes somebody else because of that. */
    @Test
    void visitorsGetNothingWithoutRedis() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, "--LOCAL_DEVELOPMENT_ACCESS=false")) {
            redis.stop();
            gateway.anonymously("GET", "/api/v1/payments", null, "Cookie", "__Host-payengine-session=" + "A".repeat(43),
                    "X-Development-Access", "true").assertProblem(503, "SESSION_STORE_UNAVAILABLE");
            gateway.anonymously("POST", "/api/v1/demo/sessions", null, "Idempotency-Key", ID)
                    .assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
            assertThat(downstream.requests()).isEmpty();
        }
    }

    /** The worst case: the connection exists, but no answer comes. */
    @Test
    void frozenRedisDelaysRequestsOnlyBriefly() {
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            assertThat(gateway.pay("before").status()).isEqualTo(200);
            downstream.reset();
            redis.freeze();
            try {
                long start = System.nanoTime();
                List<Response> responses = TestGateway.concurrently(50,
                        i -> gateway.sendAsync("GET", "/api/v1/payments/" + ID, null));
                Duration duration = Duration.ofNanos(System.nanoTime() - start);

                assertThat(responses).allSatisfy(
                        response -> response.assertProblem(503, "RATE_LIMITER_UNAVAILABLE"));
                assertThat(duration).as("all wait at the same time").isLessThan(Duration.ofSeconds(5));
                assertThat(downstream.requests()).isEmpty();
            }
            finally {
                redis.unfreeze();
            }
            Awaitility.await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(gateway.pay("after").status()).isEqualTo(200));
        }
    }

    @Test
    void gatewayStartsWithoutRedisAndConnectsLater() {
        redis.stop();
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            List<Response> responses = TestGateway.concurrently(50,
                    i -> gateway.sendAsync("GET", "/api/v1/payments/" + ID, null));
            assertThat(responses).allSatisfy(response -> response.assertProblem(503, "RATE_LIMITER_UNAVAILABLE"));
            assertThat(downstream.requests()).isEmpty();
            redis.start();

            Awaitility.await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(gateway.pay("later").status()).isEqualTo(200));
        }
    }

    /** Any error of Redis is an outage, and not only a missing connection. */
    @Test
    void redisThatRefusesTheGatewayAdmitsNobody() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, "--REDIS_PASSWORD=wrong")) {
            gateway.pay("key").assertProblem(503, "RATE_LIMITER_UNAVAILABLE");
        }
        assertThat(downstream.requests()).isEmpty();
    }
}
