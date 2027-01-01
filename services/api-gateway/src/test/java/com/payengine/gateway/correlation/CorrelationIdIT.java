package com.payengine.gateway.correlation;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdIT {

    private static final String HEADER = "X-Correlation-Id";

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream, "--payengine.gateway.rate-limits.general-read.burst=200",
                "--PAYMENT_SERVICE_URL=http://127.0.0.1:1");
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
    void missingIdIsCreatedForwardedAndReturned() {
        Response response = gateway.get("/api/v1/accounts/" + ID);

        String id = response.header(HEADER);
        assertThat(UUID.fromString(id)).isNotNull();
        assertThat(received()).containsExactly(id);
        assertThat(gateway.get("/api/v1/accounts/" + ID).header(HEADER)).isNotEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dashboard-42", "a", "A.b_c-1", "0b0f2c1e-7f43-4a7e-9d7b-2f0d6b1f7a11"})
    void validIdIsKept(String id) {
        assertThat(gateway.get("/api/v1/accounts/" + ID, HEADER, id).header(HEADER)).isEqualTo(id);
        assertThat(received()).containsExactly(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "semi;colon", "quote\"", "<script>", "", "\u00e9", "a,b",
            "12345678901234567890123456789012345678901234567890123456789012345"})
    void unsafeIdIsReplacedEverywhere(String id) {
        String returned = gateway.get("/api/v1/accounts/" + ID, HEADER, id).header(HEADER);

        assertThat(UUID.fromString(returned)).isNotNull();
        assertThat(received()).containsExactly(returned);
    }

    @Test
    void everyKindOfErrorNamesTheId() {
        gateway.get("/api/v1/unknown", HEADER, "e-1").assertProblem(404, "ENDPOINT_NOT_AVAILABLE");
        Response unavailable = gateway.pay("key", HEADER, "e-2").assertProblem(503, "SERVICE_UNAVAILABLE");
        assertThat(unavailable.<String>json("$.correlationId")).isEqualTo("e-2");
        redis.drain(RateCategory.PAYMENT_CREATION);
        Response limited = gateway.pay("key", HEADER, "e-3").assertProblem(429, "RATE_LIMIT_EXCEEDED");
        assertThat(limited.<String>json("$.correlationId")).isEqualTo("e-3");
    }

    /** Threads serve many requests at a time, so an ID in the wrong entry would be easy to get. */
    @Test
    void logEntriesOfSimultaneousRequestsAreNotMixedUp() {
        ListAppender<ILoggingEvent> entries = record();
        try {
            List<Response> responses = TestGateway.concurrently(150, i -> gateway.sendAsync("GET",
                    "/api/v1/accounts/" + id(i), null, HEADER, "request-" + i));

            assertThat(responses).allMatch(response -> response.status() == 200);
            assertThat(IntStream.range(0, 150).mapToObj(i -> responses.get(i).header(HEADER)))
                    .isEqualTo(IntStream.range(0, 150).mapToObj(i -> "request-" + i).toList());
            awaitHandled(entries, 150);
        }
        finally {
            stop(entries);
        }
        Map<String, String> logged = entries.list.stream()
                .filter(entry -> entry.getMessage().equals("Request handled"))
                .collect(Collectors.toMap(entry -> entry.getKeyValuePairs().stream()
                        .filter(pair -> pair.key.equals("path")).findFirst().orElseThrow().value.toString(),
                        entry -> String.valueOf(entry.getMDCPropertyMap().get("correlationId"))));
        assertThat(logged).hasSize(150);
        for (int i = 0; i < 150; i++) {
            assertThat(logged).containsEntry("/api/v1/accounts/" + id(i), "request-" + i);
        }
    }

    @Test
    void failureIsLoggedWithTheIdAndWithoutAnythingSecret() {
        ListAppender<ILoggingEvent> entries = record();
        try {
            gateway.post("/api/v1/payments?note=secret-query", "{\"description\": \"secret-body\"}", HEADER, "f-1",
                    "Idempotency-Key", "secret-key", "Authorization", "Basic secret-credentials");
            awaitHandled(entries, 1);
        }
        finally {
            stop(entries);
        }

        assertThat(entries.list).extracting(ILoggingEvent::getMessage)
                .contains("No response from a service", "Request handled");
        assertThat(entries.list).allSatisfy(entry -> {
            assertThat(entry.getMDCPropertyMap()).containsEntry("correlationId", "f-1");
            assertThat(entry.getFormattedMessage() + entry.getKeyValuePairs() + entry.getMDCPropertyMap())
                    .doesNotContain("secret");
        });
    }

    private static ListAppender<ILoggingEvent> record() {
        ListAppender<ILoggingEvent> entries = new ListAppender<>();
        entries.list = new CopyOnWriteArrayList<>();
        entries.start();
        logger().addAppender(entries);
        return entries;
    }

    /** The entry is written after the client has received its answer. */
    private static void awaitHandled(ListAppender<ILoggingEvent> entries, int count) {
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> entries.list.stream()
                .filter(entry -> entry.getMessage().equals("Request handled")).count() >= count);
    }

    private static void stop(ListAppender<ILoggingEvent> entries) {
        logger().detachAppender(entries);
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger("com.payengine.gateway");
    }

    private static String id(int i) {
        return "00000000-0000-4000-8000-%012d".formatted(i);
    }

    private static List<String> received() {
        return downstream.requests().stream().map(LoggedRequest::getHeaders)
                .flatMap(headers -> headers.getHeader(HEADER).values().stream()).toList();
    }
}
