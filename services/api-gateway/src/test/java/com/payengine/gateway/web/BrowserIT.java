package com.payengine.gateway.web;

import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;

import com.payengine.gateway.ratelimit.RateCategory;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestGateway.Response;
import com.payengine.gateway.support.TestRedis;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.payengine.gateway.support.TestGateway.ID;
import static com.payengine.gateway.support.TestGateway.ORIGIN;
import static com.payengine.gateway.support.TestGateway.PAYMENT;
import static org.assertj.core.api.Assertions.assertThat;

/** What a page of the future frontend, and a page of anyone else, can do. */
class BrowserIT {

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.request-body-timeout=500ms");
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
    @CsvSource({"POST, /api/v1/payments, 'content-type,idempotency-key'", "GET, /api/v1/payments, x-correlation-id",
            "PATCH, /api/v1/notifications/ID/read, content-type"})
    void approvedPageMayAsk(String method, String path, String headers) {
        Response preflight = preflight(ORIGIN, method, path.replace("ID", ID), headers);

        assertThat(preflight.status()).isEqualTo(200);
        assertThat(preflight.header("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(preflight.header("Access-Control-Allow-Methods").split(",")).contains(method);
        assertThat(preflight.header("Access-Control-Allow-Headers").toLowerCase()).contains(headers.split(","));
        assertThat(preflight.header("Access-Control-Allow-Credentials")).isNull();
        assertThat(downstream.requests()).as("a preflight costs nothing and goes nowhere").isEmpty();
        assertThat(preflight.header("X-RateLimit-Remaining")).isNull();
    }

    @ParameterizedTest
    @CsvSource({"https://evil.example, POST, content-type", "http://localhost:5174, POST, content-type",
            "https://localhost:5173, POST, content-type", "null, POST, content-type",
            "http://localhost:5173, PUT, content-type", "http://localhost:5173, POST, authorization",
            "http://localhost:5173, POST, x-operator"})
    void everythingElseIsRefusedInAdvance(String origin, String method, String headers) {
        Response preflight = preflight(origin, method, "/api/v1/payments", headers);

        assertThat(preflight.status()).isEqualTo(403);
        assertThat(preflight.header("Access-Control-Allow-Origin")).isNull();
    }

    /** Forms and simple requests come without a preflight, so the request itself is refused as well. */
    @Test
    void requestOfAnotherPageIsNotForwarded() {
        Response response = gateway.pay("key", "Origin", "https://evil.example");

        assertThat(response.status()).isEqualTo(403);
        assertThat(downstream.requests()).isEmpty();
    }

    @Test
    void pageCanReadTheHeadersThatItNeeds() {
        Response response = gateway.pay("key", "Origin", ORIGIN);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.header("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(response.header("Access-Control-Expose-Headers").split(", ?")).containsExactlyInAnyOrder("Location",
                "Retry-After", "Idempotent-Replayed", "X-Correlation-Id", "X-RateLimit-Limit",
                "X-RateLimit-Remaining", "X-RateLimit-Reset");
    }

    /** Without these headers, a browser would only tell the page that something went wrong. */
    @Test
    void pageCanReadEveryError() {
        redis.drain(RateCategory.PAYMENT_CREATION);

        Response limited = gateway.pay("key", "Origin", ORIGIN).assertProblem(429, "RATE_LIMIT_EXCEEDED");
        Response unknown = gateway.get("/api/v1/unknown", "Origin", ORIGIN)
                .assertProblem(404, "ENDPOINT_NOT_AVAILABLE");

        for (Response response : new Response[] {limited, unknown}) {
            assertThat(response.header("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
            assertThat(response.header("Access-Control-Expose-Headers")).contains("Retry-After");
        }
    }

    @Test
    void requestIsLimitedToItsMaximumSize() {
        String largest = "{\"a\": \"" + "x".repeat(16 * 1024 - 9) + "\"}";
        assertThat(largest).hasSize(16 * 1024);

        assertThat(gateway.post("/api/v1/payments", largest).status()).isEqualTo(200);
        gateway.post("/api/v1/payments", largest + " ").assertProblem(413, "CONTENT_TOO_LARGE");
        assertThat(downstream.requests()).hasSize(1);
    }

    /** Without a declared length, the size is known only after reading. */
    @Test
    void sizeOfAStreamedRequestIsLimitedToo() throws Exception {
        HttpResponse<String> response = gateway.send(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + gateway.port() + "/api/v1/payments"))
                .header("Content-Type", "application/json").header("X-Development-Access", "true")
                .POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[40_000]))));

        new Response(response).assertProblem(413, "CONTENT_TOO_LARGE");
        assertThat(downstream.requests()).as("not even a part of it").isEmpty();
    }

    @Test
    void incompleteRequestIsNeverForwarded() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", gateway.port())) {
            socket.getOutputStream().write(("POST /api/v1/payments HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                    + "X-Development-Access: true\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{\"amount\": 1").getBytes());

            assertThat(new String(socket.getInputStream().readAllBytes())).startsWith("HTTP/1.1 408")
                    .contains("REQUEST_TIMEOUT");
        }
        assertThat(downstream.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "application/x-www-form-urlencoded", "application/xml", "nonsense",
            "application/problem+json"})
    void onlyJsonIsAccepted(String type) {
        gateway.send("POST", "/api/v1/payments", PAYMENT, "Content-Type", type, "Idempotency-Key", "key")
                .assertProblem(415, "UNSUPPORTED_MEDIA_TYPE");
        gateway.send("POST", "/api/v1/payments", PAYMENT).assertProblem(415, "UNSUPPORTED_MEDIA_TYPE");

        assertThat(downstream.requests()).isEmpty();
    }

    @Test
    void jsonWithACharacterSetIsAccepted() {
        assertThat(gateway.send("POST", "/api/v1/payments", PAYMENT, "Content-Type", "application/json;charset=UTF-8")
                .status()).isEqualTo(200);
    }

    private static Response preflight(String origin, String method, String path, String headers) {
        return gateway.send("OPTIONS", path, null, "Origin", origin, "Access-Control-Request-Method", method,
                "Access-Control-Request-Headers", headers);
    }
}
