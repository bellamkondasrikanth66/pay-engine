package com.payengine.gateway.forwarding;

import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.Registry;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import com.payengine.gateway.support.Visitor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static com.payengine.gateway.support.TestGateway.ID;
import static com.payengine.gateway.support.TestGateway.PAYMENT;
import static org.assertj.core.api.Assertions.assertThat;

/** What the payment service decides must arrive unchanged, and nothing may ever be sent twice. */
class PaymentForwardingIT {

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.services.payment.write-timeout=500ms",
                // Many failures on purpose, which are not the subject here.
                "--payengine.gateway.circuit-breaker.minimum-calls=1000",
                "--payengine.gateway.circuit-breaker.calls=1000");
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
    @CsvSource({"201, false", "200, true", "202, false", "202, true"})
    void outcomeOfAPaymentIsReturnedUnchanged(int status, String replayed) {
        answer(aResponse().withStatus(status).withHeader("Content-Type", "application/json")
                .withHeader("Idempotent-Replayed", replayed)
                .withHeader("Location", downstream.payment().baseUrl() + "/api/v1/payments/" + ID)
                .withHeader("Server", "internal-server").withHeader("X-Internal-Host", "payment-1")
                .withHeader("Set-Cookie", "session=1").withBody("{\"id\": \"" + ID + "\", \"amount\": 200.00}"));

        Response response = gateway.pay("order-4711");

        assertThat(response.status()).isEqualTo(status);
        assertThat(response.body()).isEqualTo("{\"id\": \"" + ID + "\", \"amount\": 200.00}");
        assertThat(response.header("Idempotent-Replayed")).isEqualTo(replayed);
        assertThat(response.header("Location")).as("valid at the gateway, and says nothing about the service")
                .isEqualTo("/api/v1/payments/" + ID);
        assertThat(response.header("Cache-Control")).isEqualTo("no-store");
        assertThat(response.http().headers().map().keySet()).map(String::toLowerCase)
                .doesNotContain("server", "x-internal-host", "set-cookie", "via");
        assertThat(downstream.requests()).singleElement().satisfies(request -> {
            assertThat(request.header("Idempotency-Key").values()).containsExactly("order-4711");
            assertThat(request.getBodyAsString()).isEqualTo(PAYMENT);
        });
    }

    @ParameterizedTest
    @CsvSource({"400, INVALID_PAYMENT_REQUEST", "404, ACCOUNT_NOT_FOUND", "409, IDEMPOTENCY_CONFLICT",
            "422, INSUFFICIENT_FUNDS", "500, INTERNAL_ERROR", "502, LEDGER_REQUEST_INVALID",
            "503, LEDGER_SERVICE_UNAVAILABLE"})
    void errorOfTheServiceIsNotReplaced(int status, String code) {
        String problem = """
                {"type": "about:blank", "status": %d, "code": "%s", "payment": {"id": "%s", "status": "REJECTED"}}"""
                .formatted(status, code, ID);
        answer(aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json")
                .withHeader("Idempotent-Replayed", "false").withBody(problem));

        Response response = gateway.pay("order-4711");

        assertThat(response.status()).isEqualTo(status);
        assertThat(response.header("Content-Type")).isEqualTo("application/problem+json");
        assertThat(response.body()).isEqualTo(problem);
        assertThat(response.header("Idempotent-Replayed")).isEqualTo("false");
    }

    /** The gateway never invents a key. Whether one is needed is up to the payment service. */
    @Test
    void missingIdempotencyKeyStaysAValidationError() {
        String problem = """
                {"status": 400, "code": "INVALID_PAYMENT_REQUEST", "errors": [{"field": "Idempotency-Key"}]}""";
        downstream.payment().stubFor(post("/api/v1/payments").withHeader("Idempotency-Key", absent())
                .willReturn(aResponse().withStatus(400).withBody(problem)));

        Response response = gateway.post("/api/v1/payments", PAYMENT);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).isEqualTo(problem);
    }

    @Test
    void timeoutLeavesTheOutcomeOpenAndTheSameKeyFindsIt() {
        // The payment service has carried out the payment, but its answer comes too late.
        downstream.payment().stubFor(post("/api/v1/payments").withHeader("Idempotency-Key", equalTo("order-4711"))
                .inScenario("lost").whenScenarioStateIs(STARTED).willSetStateTo("PAID")
                .willReturn(aResponse().withStatus(201).withFixedDelay(2_000)));
        downstream.payment().stubFor(post("/api/v1/payments").withHeader("Idempotency-Key", equalTo("order-4711"))
                .inScenario("lost").whenScenarioStateIs("PAID")
                .willReturn(aResponse().withStatus(200).withHeader("Idempotent-Replayed", "true")
                        .withBody("{\"status\": \"COMPLETED\"}")));

        Response lost = gateway.pay("order-4711").assertProblem(504, "GATEWAY_TIMEOUT");

        assertThat(lost.<String>json("$.outcome")).isEqualTo("UNKNOWN");
        assertThat(lost.<String>json("$.detail")).contains("may still carry it out", "same Idempotency-Key");
        assertThat(downstream.requests()).as("the gateway does not try again").hasSize(1);

        Response found = gateway.pay("order-4711");
        assertThat(found.status()).isEqualTo(200);
        assertThat(found.header("Idempotent-Replayed")).isEqualTo("true");
        assertThat(downstream.requests()).hasSize(2)
                .extracting(request -> request.getHeader("Idempotency-Key")).containsOnly("order-4711");
    }

    /** Reactor Netty would repeat these requests by itself if it was allowed to. */
    @ParameterizedTest
    @EnumSource(value = Fault.class, names = {"CONNECTION_RESET_BY_PEER", "EMPTY_RESPONSE", "RANDOM_DATA_THEN_CLOSE"})
    void brokenConnectionIsNeverRetried(Fault fault) {
        // The second attempt uses a connection that was open before, which is when retries happen.
        for (int i = 0; i < 3; i++) {
            assertThat(gateway.pay("warm-up").status()).isEqualTo(200);
        }
        downstream.reset();
        answer(aResponse().withFault(fault));

        Response lost = gateway.pay("order-4711").assertProblem(502, "BAD_GATEWAY");

        assertThat(lost.<String>json("$.outcome")).isEqualTo("UNKNOWN");
        assertThat(lost.<String>json("$.detail")).contains("same Idempotency-Key");
        assertThat(downstream.requests()).hasSize(1);
    }

    @Test
    void refundIsForwardedLikeAPayment() {
        String path = "/api/v1/payments/" + ID + "/refund";
        downstream.payment().stubFor(post(path).willReturn(aResponse().withStatus(202)
                .withHeader("Location", "http://localhost:8082/api/v1/refunds/" + ID)));

        Response response = gateway.post(path, "{\"reason\": \"Wrong item\"}", "Idempotency-Key", "refund-1");

        assertThat(response.status()).isEqualTo(202);
        assertThat(response.header("Location")).isEqualTo("/api/v1/refunds/" + ID);
        assertThat(downstream.requests()).extracting(request -> request.getHeader("Idempotency-Key"))
                .containsExactly("refund-1");
    }

    @Test
    void onlyKnownHeadersReachAService() {
        Visitor visitor = Visitor.with(gateway, new Registry(downstream), UUID.randomUUID());
        visitor.send("POST", "/api/v1/payments", TestGateway.PAYMENT, "Idempotency-Key", "order-4711", "Accept",
                "application/json", "Authorization", "Basic b3BlcmF0b3I6c2VjcmV0",
                "Proxy-Authorization", "Basic x", "X-Operator", "admin", "X-Operator-Name",
                "admin", "X-User-Id", "1", "X-Account-Id", "2", "X-Client-Id", "3", "X-Forwarded-For", "127.0.0.1",
                "X-Forwarded-Host", "localhost", "X-Real-IP", "127.0.0.1", "Forwarded", "for=127.0.0.1",
                "X-Controlled-Failure", "LEDGER_UNAVAILABLE", "X-Invented", "anything");

        assertThat(downstream.payment().findAll(anyRequestedFor(anyUrl()))).singleElement().satisfies(request -> {
            assertThat(request.getHeaders().keys()).map(String::toLowerCase).containsExactlyInAnyOrder("host",
                    "accept", "content-type", "content-length", "idempotency-key", "x-correlation-id", "via",
                    "user-agent", "authorization", "x-workspace-id");
            assertThat(request.getHeader("Authorization")).as("of the gateway, not of the client")
                    .isNotEqualTo("Basic b3BlcmF0b3I6c2VjcmV0");
            assertThat(request.getHeader("User-Agent")).as("of the gateway, not of the client")
                    .startsWith("ReactorNetty/");
            // Operator functions refuse requests that carry this header.
            assertThat(request.getHeader("Via")).isEqualTo("1.1 api-gateway");
        });
    }

    private static void answer(ResponseDefinitionBuilder response) {
        downstream.payment().stubFor(post("/api/v1/payments").willReturn(response));
    }
}
