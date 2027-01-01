package com.payengine.gateway.web;

import java.util.List;
import java.util.stream.Stream;

import com.payengine.gateway.ratelimit.RateCategory;
import com.payengine.gateway.route.DownstreamService;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;

import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

class RequestMetricsIT {

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream, "--LEDGER_SERVICE_URL=http://127.0.0.1:1");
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

    @Test
    void requestsAreCountedByCategoryAndStatus() {
        double paidBefore = requests("PAYMENT_CREATION", "200");
        gateway.pay("key");
        gateway.pay("key");
        double unknownBefore = requests("NONE", "404");
        redis.drain(RateCategory.REFUND_CREATION);
        gateway.post("/api/v1/payments/" + ID + "/refund", "{}").assertProblem(429, "RATE_LIMIT_EXCEEDED");
        gateway.get("/api/v1/ledger/transactions/" + ID).assertProblem(503, "SERVICE_UNAVAILABLE");
        gateway.get("/api/v1/unknown/" + ID).assertProblem(404, "ENDPOINT_NOT_AVAILABLE");

        assertThat(requests("PAYMENT_CREATION", "200") - paidBefore).isEqualTo(2);
        assertThat(requests("REFUND_CREATION", "429")).isEqualTo(1);
        assertThat(requests("GENERAL_READ", "503")).isEqualTo(1);
        assertThat(requests("NONE", "404") - unknownBefore).isEqualTo(1);
    }

    /** Labels with an ID, address or path would create a new time series for every request. */
    @Test
    void labelsHaveOnlyAFewValues() {
        gateway.pay("key", "X-Correlation-Id", "label-test");
        gateway.get("/api/v1/invented/" + ID);
        List<String> allowed = Stream.of(Stream.of(RateCategory.values()), Stream.of(DownstreamService.values()),
                        Stream.of("NONE", "TIMEOUT", "UNAVAILABLE", "CONNECTION_LOST", "CIRCUIT_OPEN", "CANCELLED"))
                .flatMap(values -> values).map(Object::toString).toList();

        List<Meter> meters = gateway.bean(MeterRegistry.class).getMeters().stream()
                .filter(meter -> meter.getId().getName().startsWith("payengine.")).toList();

        assertThat(meters).isNotEmpty();
        assertThat(meters.stream().flatMap(meter -> meter.getId().getTags().stream())).extracting(Tag::getValue)
                .allMatch(value -> allowed.contains(value) || value.matches("[1-5][0-9]{2}"));
        assertThat(gateway.bean(MeterRegistry.class).getMeters().stream()
                .flatMap(meter -> meter.getId().getTags().stream())).extracting(Tag::getValue)
                .noneMatch(value -> value.contains(ID) || value.contains("label-test"));
    }

    @Test
    void onlyHealthAndMetricsAreExposed() {
        assertThat(gateway.get("/actuator").body()).contains("health", "metrics", "prometheus")
                .doesNotContain("gateway/routes", "env", "beans", "heapdump");
        assertThat(gateway.get("/actuator/health").<String>json("$.status")).isEqualTo("UP");
        assertThat(gateway.get("/actuator/health").body()).as("no details").doesNotContain("redis", "version");
        assertThat(gateway.get("/actuator/metrics/payengine.gateway.redis.failures").status()).isEqualTo(200);
    }

    @Test
    void prometheusCanReadTheMetrics() {
        gateway.pay("key");

        assertThat(gateway.get("/actuator/prometheus").body()).contains(
                "payengine_gateway_requests_seconds_bucket{category=\"PAYMENT_CREATION\",status=\"200\",le=\"10.0\"}",
                "jvm_memory_used_bytes", "process_cpu_usage").doesNotContain(ID);
    }

    private static double requests(String category, String status) {
        return gateway.metric("payengine.gateway.requests", "category", category, "status", status);
    }
}
