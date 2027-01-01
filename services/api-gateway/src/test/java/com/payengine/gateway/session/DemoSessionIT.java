package com.payengine.gateway.session;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.payengine.gateway.ratelimit.RateCategory;
import com.payengine.gateway.route.DownstreamService;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.payengine.gateway.support.Visitor.CURRENT;
import static com.payengine.gateway.support.Visitor.SESSIONS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

/** What anonymous visitors can do, as they would meet the gateway on a server. */
@ExtendWith(OutputCaptureExtension.class)
class DemoSessionIT {

    private static final String READ = "/api/v1/payments";

    private static final String METRICS_TOKEN = "collector-0123456789-0123456789-0123456789";

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    private Registry registry;

    private final UUID workspace = UUID.randomUUID();

    @BeforeAll
    static void start() {
        redis = TestRedis.shared();
        downstream = Downstream.shared();
        gateway = TestGateway.start(redis, downstream, "--LOCAL_DEVELOPMENT_ACCESS=false",
                "--METRICS_TOKEN=" + METRICS_TOKEN);
    }

    @AfterAll
    static void stop() {
        gateway.close();
    }

    @BeforeEach
    void reset() {
        redis.clear();
        downstream.reset();
        registry = new Registry(downstream);
    }

    @Test
    void visitorGetsAWorkspaceAndEntersItWhenItIsReady() {
        registry.launches(workspace, "PROVISIONING");
        Visitor visitor = new Visitor(gateway);

        Response launched = visitor.launch();

        assertThat(launched.status()).isEqualTo(200);
        assertThat(launched.<Map<String, Object>>json("$")).containsOnlyKeys("status", "stage", "generation",
                "csrfToken", "expiresAt", "endsAt", "serverTime", "developmentAccess")
                .containsEntry("status", "PREPARING").containsEntry("stage", "ACCOUNTS")
                .containsEntry("developmentAccess", false);
        assertThat(launched.header("Set-Cookie")).matches("__Host-payengine-session=[A-Za-z0-9_-]{43}; "
                + "Max-Age=7(199|200|198); Expires=[^;]+; Path=/; Secure; HTTPOnly; SameSite=Strict");
        visitor.pay().assertProblem(409, "WORKSPACE_NOT_READY");
        assertThat(downstream.payment().getAllServeEvents()).isEmpty();

        registry.has(workspace, 1, "READY");
        assertThat(visitor.describe().<String>json("$.status")).isEqualTo("READY");
        assertThat(visitor.send("GET", READ, null, "X-Workspace-Id", UUID.randomUUID().toString()).status())
                .isEqualTo(200);
        assertThat(visitor.pay().status()).isEqualTo(200);

        for (LoggedRequest request : downstream.payment().findAll(
                anyRequestedFor(
                        anyUrl()))) {
            assertThat(request.getHeaders().getHeader("X-Workspace-Id").values()).containsExactly(workspace.toString());
            assertThat(request.getHeaders().getHeader("Cookie").isPresent()).isFalse();
            assertThat(request.getHeaders().getHeader("X-CSRF-Token").isPresent()).isFalse();
        }
    }

    @Test
    void nobodyGetsInWithoutAnActiveSession() {
        Visitor invented = new Visitor(gateway);
        invented.token = "A".repeat(43);
        invented.generation = 1;

        for (Visitor visitor : List.of(new Visitor(gateway), invented)) {
            visitor.send("GET", READ, null).assertProblem(401, "SESSION_REQUIRED");
            visitor.send("GET", READ, null, "X-Development-Access", "true").assertProblem(401, "SESSION_REQUIRED");
            visitor.send("GET", "/api/v1/unknown", null).assertProblem(401, "SESSION_REQUIRED");
            visitor.send("POST", CURRENT + "/extend", null).assertProblem(401, "SESSION_REQUIRED");
            assertThat(visitor.describe().<String>json("$.status")).isEqualTo("NONE");
        }
        assertThat(gateway.anonymously("GET", "/actuator/metrics", null).status()).isEqualTo(401);
        assertThat(gateway.anonymously("GET", "/actuator/health", null).status()).isEqualTo(200);
        assertThat(downstream.requests()).isEmpty();
    }

    /** The collector is inside the private network. Visitors come through the public proxy. */
    @Test
    void onlyTheCollectorReadsTheMetrics() {
        String metrics = "/actuator/prometheus";
        String token = "Bearer " + METRICS_TOKEN;

        assertThat(gateway.anonymously("GET", metrics, null, "Authorization", token).body())
                .contains("jvm_memory_used_bytes");
        assertThat(gateway.anonymously("GET", metrics, null).status()).isEqualTo(401);
        assertThat(gateway.anonymously("GET", metrics, null, "Authorization", "Bearer " + "x".repeat(40)).status())
                .isEqualTo(401);
        assertThat(gateway.anonymously("GET", metrics, null, "Authorization", token, "X-Forwarded-For", "203.0.113.7")
                .status()).as("through the proxy").isEqualTo(401);
        for (String other : List.of("/actuator/metrics", "/actuator", "/actuator/env", READ)) {
            assertThat(gateway.anonymously("GET", other, null, "Authorization", token).status()).as(other)
                    .isEqualTo(401);
        }
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        visitor.send("GET", metrics, null).assertProblem(404, "ENDPOINT_NOT_AVAILABLE");
    }

    @Test
    void visitorsAreSeparate() {
        UUID other = UUID.randomUUID();
        Visitor first = Visitor.with(gateway, registry, workspace);
        Visitor second = Visitor.with(gateway, registry, other);

        first.send("GET", "/api/v1/refunds/" + TestGateway.ID, null);
        second.send("GET", "/api/v1/payments/" + TestGateway.ID, null);

        assertThat(first.token).isNotEqualTo(second.token);
        assertThat(first.csrf).isNotEqualTo(second.csrf);
        assertThat(downstream.payment().getAllServeEvents())
                .extracting(event -> event.getRequest().getUrl().contains("refunds"),
                        event -> event.getRequest().getHeader("X-Workspace-Id"))
                .containsExactlyInAnyOrder(tuple(true, workspace.toString()),
                        tuple(false, other.toString()));
        first.csrf = second.csrf;
        first.pay().assertProblem(403, "CSRF_TOKEN_INVALID");
    }

    @Test
    void launchCanBeRepeated() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        String token = visitor.token;

        assertThat(visitor.launch().<String>json("$.status")).isEqualTo("READY");
        assertThat(visitor.token).as("an existing session is kept").isEqualTo(token);
        assertThat(registry.requests("PUT", Registry.LAUNCHES)).isEqualTo(1);

        registry.knowsLaunch(workspace);
        redis.drain(RateCategory.DEMO_LAUNCH);
        Visitor afterLostResponse = new Visitor(gateway);
        assertThat(afterLostResponse.launch().<String>json("$.status")).isEqualTo("READY");
        assertThat(registry.requests("PUT", Registry.LAUNCHES)).as("no second workspace").isEqualTo(1);
        assertThat(redis.readSession(afterLostResponse.token, "workspace")).isEqualTo(workspace.toString());
    }

    /** Otherwise somebody could prepare a cookie, and later use the session of whoever receives it. */
    @Test
    void sessionNeverUsesATokenFromOutside() {
        registry.launches(workspace, "READY");
        Visitor visitor = new Visitor(gateway);
        visitor.token = "B".repeat(43);

        visitor.launch();

        assertThat(visitor.token).isNotEqualTo("B".repeat(43));
        assertThat(redis.hasSession("B".repeat(43))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1", "not-a-uuid", "0B0F2C1E-7F43-4A7E-9D7B-2F0D6B1F7A11"})
    void launchNeedsAKeyThatNobodyCanGuess(String key) {
        gateway.anonymously("POST", SESSIONS, null, "Idempotency-Key", key).assertProblem(400, "BAD_REQUEST");
        assertThat(downstream.requests()).isEmpty();
    }

    @Test
    void launchesAreLimitedForEachAddress() {
        for (int i = 0; i < 5; i++) {
            Visitor.with(gateway, registry, UUID.randomUUID());
        }

        Response refused = new Visitor(gateway).launch().assertProblem(429, "RATE_LIMIT_EXCEEDED");

        assertThat(Integer.parseInt(refused.header("Retry-After"))).isBetween(600, 720);
        assertThat(registry.requests("PUT", Registry.LAUNCHES)).isEqualTo(5);
    }

    @Test
    void friendlyMessageWhenAllWorkspacesAreInUse() {
        registry.refuses(Registry.LAUNCHES, 503, "DEMO_CAPACITY_REACHED",
                "All demo workspaces are currently in use. Please try again shortly.");

        Response refused = new Visitor(gateway).launch().assertProblem(503, "DEMO_CAPACITY_REACHED");

        assertThat(refused.<String>json("$.detail"))
                .isEqualTo("All demo workspaces are currently in use. Please try again shortly.");
        assertThat(refused.header("Set-Cookie")).isNull();
    }

    @Test
    void changesNeedTheTokenOfTheSession() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        String right = visitor.csrf;

        for (String wrong : new String[] {null, "", "C".repeat(43)}) {
            visitor.csrf = wrong;
            visitor.pay().assertProblem(403, "CSRF_TOKEN_INVALID");
            visitor.send("POST", CURRENT + "/reset", null).assertProblem(403, "CSRF_TOKEN_INVALID");
            visitor.send("DELETE", CURRENT, null).assertProblem(403, "CSRF_TOKEN_INVALID");
            assertThat(visitor.send("GET", READ, null).status()).isEqualTo(200);
        }
        visitor.csrf = right;
        assertThat(visitor.pay().status()).isEqualTo(200);
    }

    @Test
    void otherWebsitesCannotUseTheSession() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);

        assertThat(visitor.send("GET", CURRENT, null, "Origin", "https://evil.example").status()).isEqualTo(403);
        assertThat(visitor.send("GET", READ, null, "Origin", "https://evil.example").status()).isEqualTo(403);
        Response preflight = gateway.anonymously("OPTIONS", SESSIONS, null, "Origin", "https://evil.example",
                "Access-Control-Request-Method", "POST");
        assertThat(preflight.status()).isEqualTo(403);
        Response ours = visitor.send("GET", CURRENT, null, "Origin", TestGateway.ORIGIN);
        assertThat(ours.header("Access-Control-Allow-Credentials")).isNull();
    }

    @Test
    void resetReplacesTheWorkspaceOnce() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        Visitor otherTab = visitor.at(gateway);
        UUID next = UUID.randomUUID();
        registry.replaces(workspace, next, 2, "READY");

        Response reset = visitor.reset();
        assertThat(reset.<Integer>json("$.generation")).isEqualTo(2);
        Response repeated = otherTab.send("POST", CURRENT + "/reset", null);
        assertThat(repeated.<Integer>json("$.generation")).as("a second click").isEqualTo(2);
        assertThat(registry.requests("POST", Registry.PATH + "/.*/replacement")).isEqualTo(1);

        otherTab.pay().assertProblem(409, "WORKSPACE_REPLACED");
        otherTab.send("GET", READ, null).assertProblem(409, "WORKSPACE_REPLACED");
        otherTab.generation = null;
        otherTab.pay().assertProblem(409, "WORKSPACE_REPLACED");
        assertThat(downstream.payment().getAllServeEvents()).isEmpty();

        assertThat(visitor.pay().status()).isEqualTo(200);
        assertThat(downstream.payment().getAllServeEvents().getFirst().getRequest().getHeader("X-Workspace-Id"))
                .isEqualTo(next.toString());
    }

    @Test
    void simultaneousResetsLeadToTheSameWorkspace() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        UUID next = UUID.randomUUID();
        registry.replaces(workspace, next, 2, "READY");

        List<Response> responses = TestGateway.concurrently(3,
                i -> visitor.sendAsync("POST", CURRENT + "/reset", null));

        assertThat(responses).allSatisfy(response -> {
            assertThat(response.status()).as(response.body()).isEqualTo(200);
            assertThat(response.<Integer>json("$.generation")).isEqualTo(2);
        });
        assertThat(redis.readSession(visitor.token, "workspace")).isEqualTo(next.toString());
        assertThat(registry.requests("POST", Registry.PATH + "/" + next + "/retirement")).isZero();
    }

    @Test
    void resetsAreLimitedUnlessThePreparationHasFailed() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        UUID current = workspace;
        for (int generation = 2; generation <= 4; generation++) {
            UUID next = UUID.randomUUID();
            registry.replaces(current, next, generation, "READY");
            assertThat(visitor.reset().<Integer>json("$.generation")).isEqualTo(generation);
            current = next;
        }
        registry.replaces(current, UUID.randomUUID(), 5, "READY");
        visitor.reset().assertProblem(429, "RATE_LIMIT_EXCEEDED");

        UUID broken = UUID.randomUUID();
        registry.launches(broken, "FAILED");
        Visitor unlucky = new Visitor(gateway);
        assertThat(unlucky.launch().<String>json("$.status")).isEqualTo("FAILED");
        UUID previous = broken;
        for (int generation = 2; generation <= 6; generation++) {
            UUID next = UUID.randomUUID();
            registry.replaces(previous, next, generation, "FAILED");
            assertThat(unlucky.reset().status()).isEqualTo(200);
            previous = next;
        }
    }

    @Test
    void onlyAskingForItExtendsASession() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        String expires = redis.readSession(visitor.token, "expires");
        for (int i = 0; i < 5; i++) {
            visitor.describe();
            visitor.send("GET", "/api/v1/notifications/summary", null);
        }
        assertThat(redis.readSession(visitor.token, "expires")).as("after polling").isEqualTo(expires);

        registry.extendsBy(workspace, Duration.ofMinutes(55));
        Response extended = visitor.send("POST", CURRENT + "/extend", null);
        assertThat(Instant.parse(extended.json("$.expiresAt")))
                .isCloseTo(Instant.now().plus(Duration.ofMinutes(55)), within(Duration.ofSeconds(20)));
        assertThat(Long.parseLong(redis.readSession(visitor.token, "expires"))).isGreaterThan(Long.parseLong(expires));
    }

    @Test
    void sessionEndsByItself() {
        registry.launches(workspace, "READY");
        downstream.server(DownstreamService.ACCOUNT).stubFor(
                put(
                        urlPathMatching(Registry.LAUNCHES))
                        .willReturn(Registry.workspace(workspace, 1, "READY", Duration.ofMillis(1500))));
        Visitor visitor = new Visitor(gateway);
        visitor.launch();
        String token = visitor.token;
        assertThat(visitor.send("GET", READ, null).status()).isEqualTo(200);

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(redis.hasSession(token)).isFalse());

        visitor.send("GET", READ, null).assertProblem(401, "SESSION_REQUIRED");
        visitor.pay().assertProblem(401, "SESSION_REQUIRED");
        Response none = visitor.describe();
        assertThat(none.<String>json("$.status")).isEqualTo("NONE");
        assertThat(none.header("Set-Cookie")).contains("Max-Age=0");
    }

    @Test
    void visitorCanLeave() {
        double started = gateway.metric("payengine.gateway.sessions", "event", "STARTED");
        double ended = gateway.metric("payengine.gateway.sessions", "event", "ENDED");
        double unknown = gateway.metric("payengine.gateway.sessions", "event", "UNKNOWN");
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        Visitor otherTab = visitor.at(gateway);

        Response left = visitor.send("DELETE", CURRENT, null);

        assertThat(left.status()).isEqualTo(204);
        assertThat(left.header("Set-Cookie")).contains("Max-Age=0");
        assertThat(registry.requests("POST", Registry.PATH + "/" + workspace + "/retirement")).isEqualTo(1);
        otherTab.send("GET", READ, null).assertProblem(401, "SESSION_REQUIRED");
        assertThat(otherTab.send("DELETE", CURRENT, null).status()).as("repeated").isEqualTo(204);
        assertThat(gateway.metric("payengine.gateway.sessions", "event", "STARTED")).isEqualTo(started + 1);
        assertThat(gateway.metric("payengine.gateway.sessions", "event", "ENDED")).isEqualTo(ended + 1);
        assertThat(gateway.metric("payengine.gateway.sessions", "event", "UNKNOWN")).isEqualTo(unknown + 2);
    }

    @Test
    void visitorCanLeaveWhileTheAccountServiceIsNotAvailable() {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        registry.refuses(Registry.PATH + "/.*", 500, "INTERNAL_ERROR", "");
        Visitor otherTab = visitor.at(gateway);

        assertThat(visitor.send("DELETE", CURRENT, null).status()).isEqualTo(204);
        otherTab.send("GET", READ, null).assertProblem(401, "SESSION_REQUIRED");
        new Visitor(gateway).launch().assertProblem(503, "SERVICE_UNAVAILABLE");
    }

    /** Everybody shares one address here, but every visitor has quotas of their own. */
    @Test
    void oneVisitorCannotUseUpTheQuotaOfAnother() {
        Visitor first = Visitor.with(gateway, registry, workspace);
        Visitor second = Visitor.with(gateway, registry, UUID.randomUUID());
        List<Response> many = TestGateway.concurrently(15, i -> first.sendAsync("POST", "/api/v1/payments",
                TestGateway.PAYMENT, "Idempotency-Key", "key-" + i));

        assertThat(many).filteredOn(response -> response.status() == 429).hasSizeGreaterThanOrEqualTo(4);
        assertThat(second.pay().status()).isEqualTo(200);
    }

    @Test
    void logsContainNothingThatOpensASession(CapturedOutput output) {
        Visitor visitor = Visitor.with(gateway, registry, workspace);
        visitor.pay();
        visitor.csrf = "wrong";
        visitor.pay();
        visitor.send("GET", "/api/v1/unknown", null);

        assertThat(output.getAll()).contains("Request handled").doesNotContain(visitor.token,
                SessionTokens.hash(visitor.token), redis.readSession(visitor.token, "csrf"));
    }
}
