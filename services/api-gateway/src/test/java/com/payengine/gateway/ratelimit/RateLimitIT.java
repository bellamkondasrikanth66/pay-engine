package com.payengine.gateway.ratelimit;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.route.ApprovedEndpoint;
import com.payengine.gateway.route.ApprovedEndpoints;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.Registry;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import com.payengine.gateway.support.TestRedis.Bucket;
import com.payengine.gateway.support.Visitor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Uses the quotas of application.yml. No test waits for a refill: they change the time that Redis has
 * stored with a bucket, and check the result against the time at which Redis has really calculated.
 */
class RateLimitIT {

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream);
    }

    @AfterAll
    static void stop() {
        gateway.close();
    }

    @BeforeEach
    void reset() {
        redis.clear();
        downstream.reset();
    }

    @ParameterizedTest
    @CsvSource({"GENERAL_READ, 120, 30", "ACCOUNT_CREATION, 20, 5", "PAYMENT_CREATION, 30, 10",
            "REFUND_CREATION, 10, 3", "FRAUD_ANALYTICS, 60, 15", "RECONCILIATION_ANALYTICS, 30, 10",
            "NOTIFICATION_READ, 120, 30", "NOTIFICATION_UPDATE, 60, 20",
            "SIMULATION_START, 10, 3", "SIMULATION_READ, 120, 30"})
    void quotaIsPerMinuteAndNotPerSecond(RateCategory category, int perMinute, int burst) {
        Response first = request(category);

        assertThat(first.status()).isEqualTo(200);
        assertThat(first.header("X-RateLimit-Limit")).isEqualTo(Integer.toString(burst));
        assertThat(first.header("X-RateLimit-Remaining")).isEqualTo(Integer.toString(burst - 1));
        assertThat(first.header("Retry-After")).isNull();
        // A minute consists of 60000 milliseconds, so one request is worth 60000 units.
        Bucket before = redis.read(category);
        assertThat(before.level()).isEqualTo((burst - 1) * 60_000L);

        request(category);
        Bucket after = redis.read(category);
        assertThat(after.level()).isEqualTo(Math.min(burst * 60_000L,
                before.level() + (after.updated() - before.updated()) * perMinute) - 60_000L);
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.MATCH_NONE, names = "DEMO_.*")
    void burstIsTheMostThatIsPossibleAtOnce(RateCategory category) {
        GatewayProperties.Quota quota = gateway.bean(GatewayProperties.class).rateLimits().get(category);
        request(category);
        // However long nobody has asked, more than the burst cannot be saved up.
        redis.letTimePass(category, 3_600_000);
        request(category);
        assertThat(redis.read(category).level()).isEqualTo((quota.burst() - 1) * quota.per().toMillis());
    }

    @Test
    void emptyBucketRefusesAndSaysHowLongToWait() {
        empty(RateCategory.REFUND_CREATION);

        Response refused = request(RateCategory.REFUND_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");

        // Ten per minute: the next one in six seconds, and all three in eighteen.
        assertThat(refused.header("Retry-After")).isEqualTo("6");
        assertThat(refused.header("X-RateLimit-Limit")).isEqualTo("3");
        assertThat(refused.header("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(refused.header("X-RateLimit-Reset")).isEqualTo("18");
        assertThat(refused.<String>json("$.detail")).contains("6 seconds");
        assertThat(refused.<String>json("$.outcome")).isEqualTo("NOT_PERFORMED");
        assertThat(downstream.requests()).as("a refused request never reaches a service").isEmpty();
    }

    @Test
    void waitingAsLongAsToldIsEnough() {
        empty(RateCategory.REFUND_CREATION);
        Response refused = request(RateCategory.REFUND_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");

        redis.letTimePass(RateCategory.REFUND_CREATION, 1000 * Long.parseLong(refused.header("Retry-After")));

        assertThat(request(RateCategory.REFUND_CREATION).status()).isEqualTo(200);
        request(RateCategory.REFUND_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");
    }

    /** Otherwise a client that keeps asking would never be admitted again. */
    @Test
    void refusedRequestCostsNothing() {
        empty(RateCategory.REFUND_CREATION);
        long before = redis.read(RateCategory.REFUND_CREATION).level();
        for (int i = 0; i < 5; i++) {
            request(RateCategory.REFUND_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");
        }

        assertThat(redis.read(RateCategory.REFUND_CREATION).level()).isNotNegative()
                .isGreaterThanOrEqualTo(before);
    }

    @Test
    void categoriesAreIndependent() {
        empty(RateCategory.PAYMENT_CREATION);

        request(RateCategory.PAYMENT_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");
        for (RateCategory other : RateCategory.values()) {
            if (other != RateCategory.PAYMENT_CREATION && !other.name().startsWith("DEMO_")) {
                assertThat(request(other).status()).as(other.name()).isEqualTo(200);
            }
        }
    }

    @Test
    void clientsAreIndependent() {
        DistributedRateLimiter limiter = gateway.bean(DistributedRateLimiter.class);
        String first = "test-" + UUID.randomUUID();
        String second = "test-" + UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire(RateCategory.REFUND_CREATION, first).block().allowed()).isTrue();
        }

        assertThat(limiter.tryAcquire(RateCategory.REFUND_CREATION, first).block().allowed()).isFalse();
        RateLimitDecision other = limiter.tryAcquire(RateCategory.REFUND_CREATION, second).block();
        assertThat(other.allowed()).isTrue();
        assertThat(other.remaining()).isEqualTo(2);
    }

    /** Changing addresses, users or URLs would otherwise be an easy way to get new quotas. */
    @Test
    void nothingThatAClientWritesChangesItsQuota() {
        Visitor visitor = Visitor.with(gateway, new Registry(downstream), UUID.randomUUID());
        Set<String> remaining = new HashSet<>();
        for (String header : List.of("X-Forwarded-For", "X-Real-IP", "Forwarded", "X-User-Id", "X-Account-Id",
                "X-Client-Id", "True-Client-IP")) {
            Response response = visitor.send("GET", "/api/v1/fraud/alerts?page=" + header, null, header,
                    header.equals("Forwarded") ? "for=203.0.113.9" : "203.0.113.9");
            remaining.add(response.header("X-RateLimit-Remaining"));
        }

        // One bucket, from which each request has taken something.
        assertThat(remaining).hasSizeGreaterThan(5).doesNotContain("15");
    }

    @Test
    void bucketDisappearsAsSoonAsItWouldBeFull() {
        request(RateCategory.REFUND_CREATION);

        // One of ten per minute is missing, so it is full again after six seconds.
        assertThat(redis.expiresWithin(RateCategory.REFUND_CREATION, 6_001)).isTrue();

        empty(RateCategory.REFUND_CREATION);
        request(RateCategory.REFUND_CREATION);
        assertThat(redis.expiresWithin(RateCategory.REFUND_CREATION, 9_000)).as("still needed").isFalse();
        assertThat(redis.expiresWithin(RateCategory.REFUND_CREATION, 18_001)).isTrue();
    }

    @Test
    void refusalsAreCounted() {
        double before = gateway.metric("payengine.gateway.rate.limited", "category", "REFUND_CREATION");
        empty(RateCategory.REFUND_CREATION);

        request(RateCategory.REFUND_CREATION).assertProblem(429, "RATE_LIMIT_EXCEEDED");

        assertThat(gateway.metric("payengine.gateway.rate.limited", "category", "REFUND_CREATION"))
                .isEqualTo(before + 1);
    }

    private static void empty(RateCategory category) {
        redis.drain(category);
    }

    private static Response request(RateCategory category) {
        ApprovedEndpoint endpoint = ApprovedEndpoints.ALL.stream()
                .filter(candidate -> candidate.category() == category).findFirst().orElseThrow();
        String path = endpoint.path().replace("{id}", ID).replace("{scenario}", "lost-response");
        return endpoint.acceptsBody() ? gateway.post(path, "{}") : gateway.send(endpoint.method().name(), path, null);
    }
}
