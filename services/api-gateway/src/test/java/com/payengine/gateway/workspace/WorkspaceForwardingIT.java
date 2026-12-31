package com.payengine.gateway.workspace;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestRedis;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The services trust the gateway, so it must never pass on what a client says about itself. */
class WorkspaceForwardingIT {

    private static final String SECRET = "gateway-0123456789-0123456789-0123456789";

    private final TestRedis redis = TestRedis.shared();

    private final Downstream downstream = Downstream.shared();

    @Test
    void localRequestsUseTheDevelopmentWorkspace() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, "--API_GATEWAY_SERVICE_SECRET=" + SECRET)) {
            assertThat(gateway.get("/api/v1/payments", "X-Workspace-Id", TestGateway.ID, "Authorization",
                    "Basic " + encode("account-service:invented")).status()).isEqualTo(200);
        }

        LoggedRequest request = downstream.requests().getFirst();
        assertThat(request.getHeaders().getHeader("X-Workspace-Id").values())
                .containsExactly(RequestWorkspace.DEVELOPMENT.toString());
        assertThat(request.getHeaders().getHeader("Authorization").values())
                .containsExactly("Basic " + encode("api-gateway:" + SECRET));
    }

    @Test
    void nobodyGetsInUnlessThatIsAllowed() {
        try (TestGateway gateway = TestGateway.start(redis, downstream, "--LOCAL_DEVELOPMENT_ACCESS=false")) {
            gateway.get("/api/v1/payments").assertProblem(401, "SESSION_REQUIRED");
            gateway.pay("key").assertProblem(401, "SESSION_REQUIRED");
            gateway.get("/api/v1/unknown").assertProblem(401, "SESSION_REQUIRED");
        }
        assertThat(downstream.requests()).isEmpty();
    }

    /** A visitor without a session must not see the development data by accident. */
    @Test
    void developmentWorkspaceHasToBeAskedFor() {
        try (TestGateway gateway = TestGateway.start(redis, downstream)) {
            gateway.anonymously("GET", "/api/v1/payments", null).assertProblem(401, "SESSION_REQUIRED");
            gateway.get("/api/v1/payments", "X-Forwarded-For", "203.0.113.7").assertProblem(401, "SESSION_REQUIRED");
            gateway.get("/api/v1/payments", "Via", "1.1 proxy").assertProblem(401, "SESSION_REQUIRED");
        }
        assertThat(downstream.requests()).isEmpty();
    }

    private static String encode(String credentials) {
        return Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }
}
