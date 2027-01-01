package com.payengine.workspace.access;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.operator.OperatorOnly;
import com.payengine.workspace.WorkspaceAutoConfiguration;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

/** A service on a server, where requests without credentials get nothing. */
@SpringBootTest(properties = {"LOCAL_DEVELOPMENT_ACCESS=false", "spring.config.import=classpath:observability.yml",
        "management.prometheus.metrics.export.enabled=true", "METRICS_TOKEN=" + ServiceAccessTest.COLLECTOR,
        "spring.application.name=payment-service",
        "payengine.service-access.local-development=${LOCAL_DEVELOPMENT_ACCESS}",
        "payengine.service-access.secrets.api-gateway=" + ServiceAccessTest.GATEWAY,
        "payengine.service-access.secrets.account-service=" + ServiceAccessTest.ACCOUNT,
        "payengine.service-access.secrets.payment-service=" + ServiceAccessTest.PAYMENT})
@AutoConfigureMockMvc
class ServiceAccessTest {

    static final String GATEWAY = "gateway-0123456789-0123456789-0123456789";

    static final String ACCOUNT = "account-0123456789-0123456789-0123456789";

    static final String PAYMENT = "payment-0123456789-0123456789-0123456789";

    static final String COLLECTOR = "collector-0123456789-0123456789-0123456789";

    private final UUID workspace = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private Workspaces workspaces;

    @Test
    void approvedCallerWorksInTheWorkspaceThatItNames() {
        assertThat(as("api-gateway", GATEWAY, mvc.get().uri("/api/v1/things/1")))
                .hasStatusOk().hasBodyTextEqualTo(workspace + " true");
        assertThat(WorkspaceContext.find()).as("afterwards").isEmpty();
    }

    @Test
    void otherServicesActOfTheirOwnAccord() {
        assertThat(as("account-service", ACCOUNT, mvc.get().uri("/api/v1/things/1")))
                .hasStatusOk().hasBodyTextEqualTo(workspace + " false");
    }

    @ParameterizedTest
    @CsvSource({"/api/v1/things/1", "/api/v1/secret", "/api/v1/unknown", "/swagger-ui/index.html", "/actuator/metrics",
            "/actuator/prometheus", "/actuator/env", "/internal/v1/workspaces/3f0c0e0e-0000-4000-8000-000000000001"})
    void nothingIsAvailableWithoutCredentials(String path) {
        assertThat(mvc.get().uri(path).header("X-Workspace-Id", workspace)).hasStatus(401)
                .bodyJson().extractingPath("$.code").isEqualTo("AUTHENTICATION_REQUIRED");
    }

    @ParameterizedTest
    @CsvSource({"api-gateway, " + ACCOUNT, "api-gateway, wrong", "nobody, " + GATEWAY, "api-gateway, ''"})
    void wrongCredentialsAreRefused(String name, String secret) {
        assertThat(as(name, secret, mvc.get().uri("/api/v1/things/1"))).hasStatus(401);
    }

    @Test
    void knownServiceCannotCallWhatIsNotMeantForIt() {
        assertThat(as("api-gateway", GATEWAY, mvc.get().uri("/api/v1/secret"))).hasStatus(403)
                .bodyJson().extractingPath("$.code").isEqualTo("ACCESS_DENIED");
        assertThat(as("api-gateway", GATEWAY, mvc.delete().uri("/api/v1/things/1"))).hasStatus(403);
        assertThat(as("api-gateway", GATEWAY, mvc.put().uri("/internal/v1/workspaces/{id}", workspace)))
                .hasStatus(403);
        verifyNoInteractions(workspaces);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ALL", "1", "3f0c0e0e-0000-4000-8000-00000000000", "'; DROP TABLE accounts; --       '"})
    void workspaceHasToBeNamed(String header) {
        assertThat(mvc.get().uri("/api/v1/things/1").with(basic("api-gateway", GATEWAY))
                .header("X-Workspace-Id", header)).hasStatus(400)
                .bodyJson().extractingPath("$.code").isEqualTo("WORKSPACE_REQUIRED");
    }

    @Test
    void visitorsNeverReachTheDevelopmentWorkspace() {
        assertThat(mvc.get().uri("/api/v1/things/1").with(basic("api-gateway", GATEWAY))
                .header("X-Workspace-Id", WorkspaceContext.DEVELOPMENT)).hasStatus(403)
                .bodyJson().extractingPath("$.code").isEqualTo("WORKSPACE_NOT_ALLOWED");
    }

    @Test
    void operatorFunctionsHaveTheirOwnProtection() {
        assertThat(mvc.post().uri("/api/v1/things/1/approval")).hasStatus(403)
                .bodyJson().extractingPath("$.code").isEqualTo("OPERATOR_MODE_DISABLED");
        assertThat(as("api-gateway", GATEWAY, mvc.post().uri("/api/v1/things/1/approval"))).hasStatus(403);
    }

    @Test
    void accountServiceManagesWorkspaces() {
        UUID used = UUID.randomUUID();
        given(workspaces.register(workspace)).willReturn(true);

        assertThat(mvc.put().uri("/internal/v1/workspaces/{id}", workspace)
                .with(basic("account-service", ACCOUNT))).hasStatus(204);
        assertThat(mvc.put().uri("/internal/v1/workspaces/{id}", used)
                .with(basic("account-service", ACCOUNT))).hasStatus(410);
        assertThat(mvc.put().uri("/internal/v1/workspaces/{id}", WorkspaceContext.DEVELOPMENT)
                .with(basic("account-service", ACCOUNT))).hasStatus(410);
        assertThat(mvc.post().uri("/internal/v1/workspaces/{id}/retirement", workspace)
                .with(basic("account-service", ACCOUNT))).hasStatus(204);
        assertThat(mvc.delete().uri("/internal/v1/workspaces/{id}", workspace)
                .with(basic("account-service", ACCOUNT))).as("unfinished").hasStatus(409);
    }

    @Test
    void outgoingRequestsSayWhoCallsAndForWhom() throws Exception {
        ClientHttpRequestInterceptor credentials = new ServiceCredentials(new ServiceIdentity("payment-service",
                PAYMENT));
        MockClientHttpRequest request = new MockClientHttpRequest(HttpMethod.GET, "/");

        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            credentials.intercept(request, new byte[0], (sent, body) -> new MockClientHttpResponse());
        }

        assertThat(request.getHeaders().getFirst("X-Workspace-Id")).isEqualTo(workspace.toString());
        assertThat(request.getHeaders().getFirst("Authorization")).startsWith("Basic ");
        assertThat(new ServiceIdentity("payment-service", PAYMENT).toString()).doesNotContain(PAYMENT);
        assertThat(new ServiceAccessProperties(false, Map.of(CallingService.API_GATEWAY, GATEWAY)).toString())
                .doesNotContain(GATEWAY);
    }

    @Test
    void collectorReadsTheMetricsAndNothingElse() {
        assertThat(mvc.get().uri("/actuator/prometheus").header("Authorization", "Bearer " + COLLECTOR))
                .hasStatusOk().bodyText().contains("jvm_memory_used_bytes");
        for (String path : List.of("/actuator/metrics", "/actuator", "/api/v1/things/1", "/api/v1/secret")) {
            assertThat(mvc.get().uri(path).header("Authorization", "Bearer " + COLLECTOR)
                    .header("X-Workspace-Id", workspace)).as(path).hasStatus(401);
        }
        assertThat(mvc.post().uri("/actuator/prometheus").header("Authorization", "Bearer " + COLLECTOR))
                .hasStatus(401);
        assertThat(mvc.get().uri("/actuator/prometheus").header("Authorization", "Bearer " + GATEWAY)).hasStatus(401);
        assertThat(as("api-gateway", GATEWAY, mvc.get().uri("/actuator/prometheus"))).as("a service").hasStatus(403);
    }

    private MockMvcRequestBuilder as(String name, String secret, MockMvcRequestBuilder request) {
        return request.with(basic(name, secret)).header("X-Workspace-Id", workspace);
    }

    static RequestPostProcessor basic(String name, String secret) {
        return request -> {
            request.addHeader("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((name + ":" + secret).getBytes()));
            return request;
        };
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, WorkspaceAutoConfiguration.class})
    @Import(Things.class)
    static class Service {

        @Bean
        EndpointAccess endpointAccess() {
            return new EndpointAccess().allow(HttpMethod.GET, "/api/v1/things/{id}", CallingService.API_GATEWAY,
                    CallingService.ACCOUNT_SERVICE);
        }
    }

    @RestController
    static class Things {

        @GetMapping({"/api/v1/things/{id}", "/api/v1/secret"})
        String get() {
            return WorkspaceContext.current() + " " + Callers.isClient();
        }

        @OperatorOnly
        @PostMapping("/api/v1/things/{id}/approval")
        void approve() {
        }
    }
}
