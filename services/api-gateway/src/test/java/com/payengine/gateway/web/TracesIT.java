package com.payengine.gateway.web;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestRedis;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

/** Traces start here. Nobody outside can take part in them, and no secret gets into them. */
class TracesIT {

    private static final String FOREIGN = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final TestRedis redis = TestRedis.shared();

    private final Downstream downstream = Downstream.shared();

    private final WireMockServer collector = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());

    @BeforeEach
    void start() {
        redis.clear();
        collector.start();
        collector.stubFor(post(anyUrl()).willReturn(ok()));
    }

    @AfterEach
    void stop() {
        collector.stop();
    }

    private TestGateway gateway(int port) {
        return TestGateway.start(redis, downstream, "--TRACING_ENABLED=true", "--TRACING_SAMPLING_PROBABILITY=1",
                "--TRACING_ENDPOINT=http://127.0.0.1:" + port + "/v1/traces");
    }

    @Test
    void theGatewayStartsEveryTraceItself() {
        try (TestGateway gateway = gateway(collector.port())) {
            String key = "secret-key-" + UUID.randomUUID();
            TestGateway.Response response = gateway.pay(key, "traceparent", FOREIGN, "tracestate", "vendor=x",
                    "Cookie", "theirs=secret-cookie", "Authorization", "Bearer secret-token");
            gateway.get("/api/v1/accounts/" + ID + "?email=ada@example.com");
            gateway.bean(SdkTracerProvider.class).forceFlush().join(5, java.util.concurrent.TimeUnit.SECONDS);

            LoggedRequest payment = downstream.requests().stream()
                    .filter(request -> request.getMethod().getName().equals("POST")).findFirst().orElseThrow();
            assertThat(payment.header("traceparent").values()).singleElement().satisfies(header ->
                    assertThat(header).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]").doesNotContain("4bf92f3577b3"));
            assertThat(payment.containsHeader("tracestate")).isFalse();

            // Texts are readable in the binary format.
            assertThat(exported()).contains("api-gateway", "correlation.id", response.header("X-Correlation-Id"))
                    .doesNotContain(key, ID, "ada@example.com", "secret-cookie", "secret-token", "service-secret",
                            "payengine:", TestGateway.ID);
        }
    }

    @Test
    void anUnreachableCollectorDoesNotAffectRequests() {
        try (TestGateway gateway = gateway(1)) {
            for (int i = 0; i < 10; i++) {
                TestGateway.Response response = gateway.get("/api/v1/accounts/" + ID);
                assertThat(response.status()).isEqualTo(200);
            }
            long start = System.nanoTime();
            gateway.bean(SdkTracerProvider.class).forceFlush().join(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(gateway.get("/api/v1/accounts/" + ID).status()).isEqualTo(200);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        }
    }

    @Test
    void withoutTracingTheHeaderOfAClientIsNotPassedOn() {
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            downstream.reset();
            gateway.get("/api/v1/accounts/" + ID, "traceparent", FOREIGN);
            assertThat(downstream.requests()).singleElement()
                    .satisfies(request -> assertThat(request.containsHeader("traceparent")).isFalse());
        }
    }

    private String exported() {
        List<LoggedRequest> requests = collector.findAll(postRequestedFor(anyUrl()));
        assertThat(requests).isNotEmpty();
        return requests.stream().map(request -> new String(request.getBody(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining());
    }
}
