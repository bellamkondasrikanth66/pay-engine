package com.payengine.workspace.access;

import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import static org.assertj.core.api.Assertions.assertThat;

/** A service on the computer of a developer, who has allowed requests without credentials. */
@SpringBootTest(classes = ServiceAccessTest.Service.class, properties = {"spring.application.name=fraud-service",
        "server.address=127.0.0.1", "payengine.service-access.local-development=true",
        "payengine.service-access.secrets.api-gateway=" + ServiceAccessTest.GATEWAY,
        "payengine.service-access.secrets.account-service=" + ServiceAccessTest.ACCOUNT})
@AutoConfigureMockMvc
class LocalDevelopmentAccessTest {

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private Workspaces workspaces;

    @Test
    void localRequestsAlwaysBelongToTheDevelopmentWorkspace() {
        assertThat(mvc.get().uri("/api/v1/secret").header("X-Workspace-Id", UUID.randomUUID())).hasStatusOk()
                .hasBodyTextEqualTo(WorkspaceContext.DEVELOPMENT + " false");
    }

    @ParameterizedTest
    @CsvSource({"Host, payengine.example.com", "X-Forwarded-For, 127.0.0.1", "Via, 1.1 proxy", "Forwarded, for=1.2.3.4",
            "Sec-Fetch-Site, cross-site"})
    void requestsThatMayComeFromElsewhereAreNotLocal(String header, String value) {
        assertThat(mvc.get().uri("/api/v1/things/1").header(header, value).with(request -> {
            if (header.equals("Host")) {
                request.setServerName(value);
            }
            return request;
        })).hasStatus(401);
    }

    @Test
    void otherComputersAreNotLocal() {
        assertThat(mvc.get().uri("/api/v1/things/1").with(request -> {
            request.setRemoteAddr("192.168.1.20");
            return request;
        })).hasStatus(401);
    }

    @Test
    void credentialsAreStillCheckedAndLimited() {
        assertThat(mvc.get().uri("/api/v1/things/1").with(ServiceAccessTest.basic("api-gateway", "wrong")))
                .hasStatus(401);
        assertThat(mvc.get().uri("/api/v1/secret")
                .with(ServiceAccessTest.basic("api-gateway", ServiceAccessTest.GATEWAY))).hasStatus(403);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            server.address=0.0.0.0                                   | must listen on this computer only
            server.address=                                          | must listen on this computer only
            payengine.service-access.secrets.api-gateway=            | api-gateway
            payengine.service-access.secrets.api-gateway=short       | api-gateway
            payengine.service-access.secrets.api-gateway=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa | api-gateway
            payengine.service-access.secrets.api-gateway=account-0123456789-0123456789-0123456789 | another service
            """)
    void unsafeConfigurationStopsTheService(String setting, String problem) {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ServiceAccessAutoConfiguration.class))
                .withBean(EndpointAccess.class, () -> new EndpointAccess().allow(HttpMethod.GET, "/api/v1/things",
                        CallingService.API_GATEWAY))
                .withPropertyValues("spring.application.name=fraud-service", "server.address=127.0.0.1",
                        "payengine.service-access.local-development=true",
                        "payengine.service-access.secrets.api-gateway=" + ServiceAccessTest.GATEWAY,
                        "payengine.service-access.secrets.account-service=" + ServiceAccessTest.ACCOUNT)
                .withPropertyValues(setting)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(problem)
                        .hasMessageNotContaining(ServiceAccessTest.ACCOUNT));
    }
}
