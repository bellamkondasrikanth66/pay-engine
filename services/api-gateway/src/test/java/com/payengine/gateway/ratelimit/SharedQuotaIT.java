package com.payengine.gateway.ratelimit;

import java.util.List;

import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.payengine.gateway.support.TestGateway.quota;
import static org.assertj.core.api.Assertions.assertThat;

/** Many requests at the same moment. The quotas do not refill, so the numbers are exact. */
class SharedQuotaIT {

    private static final String[] JSON = {"Content-Type", "application/json", "Idempotency-Key", "k"};

    private TestRedis redis;

    private Downstream downstream;

    @BeforeEach
    void reset() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
    }

    @Test
    void oneGatewayAdmitsExactlyTheBurst() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, quota("payment-creation", 10))) {
            List<Response> responses = TestGateway.concurrently(100,
                    i -> gateway.sendAsync("POST", "/api/v1/payments", "{}", JSON));

            assertAdmitted(responses, 10);
        }
    }

    @Test
    void twoGatewaysShareOneQuota() {
        try (TestGateway first = TestGateway.start(redis, downstream, quota("payment-creation", 20));
                TestGateway second = TestGateway.start(redis, downstream, quota("payment-creation", 20))) {
            List<Response> responses = TestGateway.concurrently(100, i -> (i % 2 == 0 ? first : second)
                    .sendAsync("POST", "/api/v1/payments", "{}", JSON));

            assertAdmitted(responses, 20);
            // The state is in Redis only, so a new gateway knows it too.
            try (TestGateway restarted = TestGateway.start(redis, downstream, quota("payment-creation", 20))) {
                restarted.post("/api/v1/payments", "{}").assertProblem(429, "RATE_LIMIT_EXCEEDED");
            }
        }
    }

    private void assertAdmitted(List<Response> responses, int admitted) {
        assertThat(responses).filteredOn(response -> response.status() == 200).hasSize(admitted);
        assertThat(responses).filteredOn(response -> response.status() == 429).hasSize(100 - admitted)
                .allSatisfy(response -> response.assertProblem(429, "RATE_LIMIT_EXCEEDED"));
        assertThat(downstream.requests()).hasSize(admitted);
        // Every admitted request has taken a different token.
        assertThat(responses).filteredOn(response -> response.status() == 200)
                .extracting(response -> Integer.parseInt(response.header("X-RateLimit-Remaining")))
                .doesNotHaveDuplicates().allMatch(remaining -> remaining >= 0 && remaining < admitted);
        assertThat(redis.read(RateCategory.PAYMENT_CREATION).level()).isBetween(0L, 86_400_000L - 1);
    }
}
