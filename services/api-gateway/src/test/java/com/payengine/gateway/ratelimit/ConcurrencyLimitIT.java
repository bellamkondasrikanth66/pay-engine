package com.payengine.gateway.ratelimit;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import com.payengine.gateway.route.DownstreamService;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.payengine.gateway.support.TestGateway.ID;
import static com.payengine.gateway.support.TestGateway.PAYMENT;
import static org.assertj.core.api.Assertions.assertThat;

/** Services that answer slowly fill the gateway, and what is refused then has certainly changed nothing. */
class ConcurrencyLimitIT {

    private static final String LIMIT = "--payengine.gateway.concurrency.";

    private static final String READ = "/api/v1/accounts/" + ID;

    private Downstream downstream;

    private TestGateway gateway;

    @BeforeEach
    void startSlowServices() {
        downstream = Downstream.shared();
        for (DownstreamService service : List.of(DownstreamService.ACCOUNT, DownstreamService.PAYMENT)) {
            downstream.server(service).stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(1500)));
        }
    }

    @AfterEach
    void stop() {
        gateway.close();
    }

    @Test
    void readingLeavesRoomForPayments() {
        start(4, 2, 10);
        List<CompletableFuture<HttpResponse<String>>> accepted = new ArrayList<>(read(2));
        awaitForwarded(2);

        Response refused = gateway.get(READ).assertProblem(503, "OVERLOADED");
        assertThat(refused.header("Retry-After")).isEqualTo("2");
        assertThat(refused.body()).doesNotContain("outcome");

        accepted.add(pay("first"));
        accepted.add(pay("second"));
        awaitForwarded(4);
        Response payment = new Response(pay("third").join()).assertProblem(503, "OVERLOADED");

        assertThat(payment.<String>json("$.outcome")).as("no service has seen it").isEqualTo("NOT_PERFORMED");
        assertThat(accepted).as("whoever was let in gets the answer")
                .allSatisfy(one -> assertThat(one.join().statusCode()).isEqualTo(200));
        assertThat(downstream.requests()).as("nothing was sent twice, and nothing that was refused").hasSize(4);
        assertThat(gateway.metric("payengine.gateway.errors", "code", "OVERLOADED")).isEqualTo(2);
    }

    @Test
    void roomBecomesFreeAgainWhateverHappens() {
        start(2, 1, 10, "--payengine.gateway.services.account.read-timeout=300ms");

        for (int round = 0; round < 5; round++) {
            gateway.get(READ).assertProblem(504, "GATEWAY_TIMEOUT");
        }
        CompletableFuture<HttpResponse<String>> abandoned = pay("abandoned");
        awaitForwarded(6);
        abandoned.cancel(true);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> active() == 0);
        downstream.reset();
        assertThat(gateway.pay("after").status()).isEqualTo(200);
    }

    @Test
    void oneVisitorCannotTakeEverything() {
        start(10, 2, 3);
        List<CompletableFuture<HttpResponse<String>>> accepted = read(3);
        awaitForwarded(3);

        Response refused = gateway.get(READ).assertProblem(429, "RATE_LIMIT_EXCEEDED");

        assertThat(refused.header("Retry-After")).isEqualTo("2");
        assertThat(accepted).allSatisfy(one -> assertThat(one.join().statusCode()).isEqualTo(200));
        assertThat(gateway.get(READ).status()).isEqualTo(200);
    }

    /** Timeouts are expected here, so no circuit may open. */
    private void start(int total, int reserved, int perWorkspace, String... settings) {
        List<String> all = new ArrayList<>(List.of(settings));
        all.addAll(List.of(LIMIT + "total=" + total, LIMIT + "reserved-for-changes=" + reserved,
                LIMIT + "per-workspace=" + perWorkspace, "--payengine.gateway.circuit-breaker.calls=100",
                "--payengine.gateway.circuit-breaker.minimum-calls=100"));
        gateway = TestGateway.start(TestRedis.shared(), downstream, all.toArray(String[]::new));
    }

    private List<CompletableFuture<HttpResponse<String>>> read(int count) {
        return IntStream.range(0, count).mapToObj(number -> gateway.sendAsync("GET", READ, null)).toList();
    }

    private CompletableFuture<HttpResponse<String>> pay(String key) {
        return gateway.sendAsync("POST", "/api/v1/payments", PAYMENT, "Content-Type", "application/json",
                "Idempotency-Key", key);
    }

    private double active() {
        return gateway.bean(MeterRegistry.class)
                .get("payengine.gateway.requests.active").gauge().value();
    }

    private void awaitForwarded(int count) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(20))
                .until(() -> downstream.requests().size() >= count);
    }
}
