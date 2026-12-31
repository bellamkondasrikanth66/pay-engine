package com.payengine.gateway.forwarding;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import com.payengine.gateway.route.DownstreamService;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

/** Every test has its own gateway, because circuits remember what happened before. */
class DownstreamFailureIT {

    private static final String BREAKER = "--payengine.gateway.circuit-breaker.";

    private TestRedis redis;

    private Downstream downstream;

    private TestGateway gateway;

    @BeforeEach
    void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
    }

    @AfterEach
    void stop() {
        gateway.close();
    }

    @Test
    void unreachableServiceDoesNotAffectTheOthers() {
        // Nothing listens on port 1.
        gateway = TestGateway.start(redis, downstream, "--PAYMENT_SERVICE_URL=http://127.0.0.1:1");

        Response refused = gateway.pay("key").assertProblem(503, "SERVICE_UNAVAILABLE");

        assertThat(refused.<String>json("$.outcome")).as("nothing was sent").isEqualTo("NOT_PERFORMED");
        assertThat(refused.header("Retry-After")).isNull();
        Response read = gateway.get("/api/v1/payments/" + ID).assertProblem(503, "SERVICE_UNAVAILABLE");
        assertThat(read.body()).doesNotContain("outcome");
        assertThat(gateway.get("/api/v1/accounts/" + ID).status()).isEqualTo(200);
        assertThat(gateway.metric("payengine.gateway.downstream.failures", "service", "PAYMENT", "reason",
                "UNAVAILABLE")).isEqualTo(2);
    }

    @Test
    void unknownHostIsUnavailable() {
        gateway = TestGateway.start(redis, downstream, "--LEDGER_SERVICE_URL=http://ledger.invalid:8083");

        gateway.get("/api/v1/ledger/transactions/" + ID).assertProblem(503, "SERVICE_UNAVAILABLE");
    }

    @Test
    void readsAndWritesHaveTheirOwnTimeouts() {
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.services.payment.read-timeout=200ms",
                "--payengine.gateway.services.payment.write-timeout=10s");
        slow(DownstreamService.PAYMENT, 700);

        gateway.get("/api/v1/payments/" + ID).assertProblem(504, "GATEWAY_TIMEOUT");
        assertThat(gateway.pay("key").status()).isEqualTo(200);

        assertThat(gateway.metric("payengine.gateway.downstream.failures", "service", "PAYMENT", "reason",
                "TIMEOUT")).isEqualTo(1);
    }

    @Test
    void circuitOpensForOneServiceAndClosesAfterItsRecovery() {
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.services.ledger.read-timeout=100ms",
                BREAKER + "minimum-calls=3", BREAKER + "calls=3", BREAKER + "open-duration=2s",
                BREAKER + "trial-calls=1");
        slow(DownstreamService.LEDGER, 400);
        for (int i = 0; i < 3; i++) {
            ledger().assertProblem(504, "GATEWAY_TIMEOUT");
        }
        downstream.reset();

        Response refused = ledger().assertProblem(503, "SERVICE_UNAVAILABLE");

        assertThat(refused.header("Retry-After")).isEqualTo("2");
        assertThat(downstream.requests()).as("the service gets time to recover").isEmpty();
        assertThat(gateway.get("/api/v1/accounts/" + ID).status()).isEqualTo(200);
        assertThat(gateway.metric("payengine.gateway.circuit.opened", "service", "LEDGER")).isEqualTo(1);
        assertThat(gateway.metric("payengine.gateway.downstream.failures", "service", "LEDGER", "reason",
                "CIRCUIT_OPEN")).isEqualTo(1);

        Awaitility.await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(300))
                .untilAsserted(() -> assertThat(ledger().status()).isEqualTo(200));
        assertThat(IntStream.range(0, 5).map(i -> ledger().status())).containsOnly(200);
    }

    /** A service that rejects something works. Even its internal errors say that it is reachable. */
    @Test
    void answersOfAServiceNeverOpenItsCircuit() {
        gateway = TestGateway.start(redis, downstream, BREAKER + "minimum-calls=2", BREAKER + "calls=2");
        for (int status : new int[] {400, 404, 409, 422, 500, 503}) {
            redis.clear();
            downstream.reset();
            downstream.payment().stubFor(any(anyUrl()).willReturn(aResponse().withStatus(status).withBody("{}")));

            for (int i = 0; i < 8; i++) {
                assertThat(gateway.pay("key").status()).isEqualTo(status);
            }

            assertThat(downstream.requests()).hasSize(8);
        }
        assertThat(gateway.metric("payengine.gateway.circuit.opened")).isZero();
    }

    @Test
    void waitingRequestsDoNotHoldUpOthers() {
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.services.payment.read-timeout=20s");
        slow(DownstreamService.PAYMENT, 3_000);
        List<CompletableFuture<HttpResponse<String>>> waiting = IntStream.range(0, 25)
                .mapToObj(i -> gateway.sendAsync("GET", "/api/v1/payments/" + ID, null)).toList();
        List<Response> others = TestGateway.concurrently(15,
                i -> gateway.sendAsync("GET", "/api/v1/notifications/" + ID, null));

        assertThat(others).allMatch(response -> response.status() == 200);
        assertThat(waiting).as("still waiting for the slow service").noneMatch(CompletableFuture::isDone);
        assertThat(waiting).allMatch(response -> response.join().statusCode() == 200);
    }

    private Response ledger() {
        return gateway.get("/api/v1/ledger/transactions/" + ID);
    }

    private void slow(DownstreamService service, int milliseconds) {
        downstream.server(service).stubFor(any(anyUrl())
                .willReturn(aResponse().withStatus(200).withBody("{}").withFixedDelay(milliseconds)));
    }
}
