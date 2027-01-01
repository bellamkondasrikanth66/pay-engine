package com.payengine.gateway.route;

import java.net.Socket;
import java.util.List;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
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
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.payengine.gateway.support.TestGateway.ID;
import static org.assertj.core.api.Assertions.assertThat;

class RoutingIT {

    private static TestRedis redis;

    private static Downstream downstream;

    private static TestGateway gateway;

    static final List<ApprovedEndpoint> APPROVED = ApprovedEndpoints.ALL;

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
    @FieldSource("APPROVED")
    void approvedEndpointReachesItsServiceUnchanged(ApprovedEndpoint endpoint) {
        String path = endpoint.path().replace("{id}", ID).replace("{scenario}", "lost-response");
        String body = endpoint.acceptsBody() ? "{\"a\": 1}" : null;

        Response response = body == null ? gateway.send(endpoint.method().name(), path, null)
                : gateway.post(path, body);

        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.<String>json("$.service")).isEqualTo(endpoint.service().name());
        assertThat(downstream.requests()).singleElement().satisfies(request -> {
            assertThat(request.getMethod().getName()).isEqualTo(endpoint.method().name());
            assertThat(request.getUrl()).isEqualTo(path);
            assertThat(request.getBodyAsString()).isEqualTo(body == null ? "" : body);
        });
    }

    @Test
    void queryAndPaginationParametersArePreserved() {
        String query = "?page=2&size=50&sort=createdAt,desc&status=COMPLETED&status=REFUNDED&from=2026-12-01T00%3A00"
                + "%3A00Z&description=a%20b%26c&empty=";

        gateway.get("/api/v1/payments" + query);

        assertThat(downstream.requests()).extracting(LoggedRequest::getUrl)
                .containsExactly("/api/v1/payments" + query);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            # Internal APIs, which include every way to post money directly
            POST,  /internal/v1/ledger/deposits
            POST,  /internal/v1/ledger/transfers
            POST,  /internal/v1/ledger/transactions/ID/reverse
            POST,  /internal/v1/ledger/accounts
            GET,   /internal/v1/ledger/postings/ID
            GET,   /internal/v1/ledger/verification/transactions
            GET,   /internal/v1/ledger/verification/integrity
            GET,   /internal/v1/payments/verification
            GET,   /internal/v1/payments/verification/ID/events
            GET,   /internal/v1/demo-allowance
            PUT,   /internal/v1/demo-allowance/simulations/ID
            POST,  /internal/v1/fraud/assessments
            POST,  /api/v1/ledger/deposits
            POST,  /api/v1/ledger/transfers
            # Decisions of operators
            GET,   /internal/v1/reviews
            POST,  /internal/v1/reviews/ID/approve
            POST,  /internal/v1/reviews/ID/reject
            POST,  /internal/v1/reviews/ID/retry-assessment
            POST,  /internal/v1/reviews/ID/recheck-ledger
            POST,  /internal/v1/reviews/refunds/ID/recheck-ledger
            # Rules of the fraud check and what they have found in detail
            GET,   /api/v1/fraud/rules
            GET,   /api/v1/fraud/rules/ID
            PATCH, /api/v1/fraud/rules/ID
            GET,   /api/v1/fraud/assessments/ID
            GET,   /api/v1/fraud/payments/ID/assessment
            # Investigations
            GET,   /api/v1/reconciliation/runs
            POST,  /api/v1/reconciliation/runs
            GET,   /api/v1/reconciliation/findings
            GET,   /api/v1/reconciliation/cases
            GET,   /api/v1/reconciliation/cases/ID
            POST,  /api/v1/reconciliation/cases/ID/investigation
            POST,  /api/v1/reconciliation/cases/ID/notes
            POST,  /api/v1/reconciliation/cases/ID/recheck
            POST,  /api/v1/reconciliation/cases/ID/acknowledgement
            GET,   /api/v1/reconciliation/cases/ID/test-runs
            POST,  /api/v1/reconciliation/cases/ID/test-artifact
            # Administration
            PATCH, /api/v1/accounts/ID/status
            GET,   /v3/api-docs
            GET,   /swagger-ui.html
            GET,   /payment/actuator/health
            GET,   /api/v1/payments/actuator
            # Endpoints that a service might add one day
            GET,   /api/v1/payments/export
            GET,   /api/v1/payments/ID/raw
            GET,   /api/v1/payments/timeline/ID
            GET,   /api/v1/ledger/accounts
            POST,  /api/v1/ledger/balances/ID
            GET,   /api/v2/payments
            GET,   /
            """)
    void everythingElseIsRefusedWithoutAskingAService(String method, String path) {
        String target = path.replace("ID", ID);

        gateway.send(method, target, method.equals("GET") ? null : "{}", "Content-Type", "application/json")
                .assertProblem(404, "ENDPOINT_NOT_AVAILABLE");

        assertThat(downstream.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"env", "gateway", "gateway/routes", "gateway/refresh", "configprops", "beans", "heapdump",
            "loggers", "shutdown", "threaddump", "mappings"})
    void gatewayCannotBeManaged(String endpoint) {
        gateway.get("/actuator/" + endpoint).assertProblem(404, "ENDPOINT_NOT_AVAILABLE");
        gateway.post("/actuator/" + endpoint, "{}").assertProblem(404, "ENDPOINT_NOT_AVAILABLE");
    }

    @ParameterizedTest
    @CsvSource({"DELETE, /api/v1/payments, 'GET,POST'", "PUT, /api/v1/payments/ID, GET",
            "PATCH, /api/v1/customers/ID, GET", "POST, /api/v1/ledger/accounts/ID/balance, GET",
            "DELETE, /api/v1/notifications/ID/read, PATCH", "POST, /api/v1/ledger/balances, GET",
            "PATCH, /api/v1/payments/timeline, GET", "POST, /api/v1/reconciliation/summary, GET",
            "HEAD, /api/v1/payments, 'GET,POST'"})
    void unsupportedMethodIsRefusedWithoutAskingAService(String method, String path, String allowed) {
        Response response = gateway.send(method, path.replace("ID", ID), null);

        assertThat(response.status()).isEqualTo(405);
        assertThat(response.header("Allow").split(",")).containsExactlyInAnyOrder(allowed.split(","));
        if (!method.equals("HEAD")) {
            response.assertProblem(405, "METHOD_NOT_ALLOWED");
        }
        assertThat(downstream.requests()).isEmpty();
    }

    /** An address that a client writes into the request is not where the gateway sends it. */
    @Test
    void hostHeaderDoesNotChooseTheService() throws Exception {
        try (var socket = new Socket("127.0.0.1", gateway.port())) {
            socket.getOutputStream().write(("GET /api/v1/payments/" + ID + " HTTP/1.1\r\nHost: 127.0.0.1:"
                    + downstream.server(DownstreamService.LEDGER).port() + "\r\nX-Development-Access: true\r\nConnection: close\r\n\r\n").getBytes());
            assertThat(new String(socket.getInputStream().readAllBytes())).startsWith("HTTP/1.1 200")
                    .contains("PAYMENT");
        }
    }
}
