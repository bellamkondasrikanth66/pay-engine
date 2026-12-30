package com.payengine.operator;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(classes = OperatorAccessTest.TestApplication.class, properties = {
        "payengine.operator.enabled=true", "payengine.operator.name=alex",
        "payengine.operator.password=" + OperatorAccessTest.PASSWORD})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class OperatorAccessTest {

    static final String PASSWORD = "0123456789abcdef0123456789abcdef";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private MeterRegistry metrics;

    @Test
    void validCredentialsIdentifyTheOperator() throws Exception {
        MockHttpServletResponse response = perform(post("/protected").header("X-Operator", "mallory")
                .header("X-User", "mallory").header("Authorization", basic("alex:" + PASSWORD)));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEqualTo("alex");
    }

    @Test
    void missingCredentialsAreRequested() throws Exception {
        MockHttpServletResponse response = perform(post("/protected").header("X-Operator", "alex"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).startsWith("Basic ");
        assertThat(response.getContentType()).isEqualTo("application/problem+json");
        assertThat(response.getContentAsString()).contains("\"code\":\"OPERATOR_CREDENTIALS_REQUIRED\"")
                .contains("\"instance\":\"/protected\"").contains("\"timestamp\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"alex:wrong", "alex:", "alex", ":" + PASSWORD, "Alex:" + PASSWORD, "bob:" + PASSWORD,
            "alex:" + PASSWORD + "0"})
    void wrongCredentialsAreRefusedAndNeverLogged(String credentials, CapturedOutput output) throws Exception {
        double before = denied();

        MockHttpServletResponse response = perform(post("/protected").header("Authorization", basic(credentials)));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(denied()).isEqualTo(before + 1);
        assertThat(output).contains("Operator access denied").doesNotContain(PASSWORD, basic(credentials));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer " + PASSWORD, "Basic %%%", "Basic", ""})
    void otherAuthorizationIsRefused(String authorization) throws Exception {
        assertThat(perform(post("/protected").header("Authorization", authorization)).getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"192.168.1.20", "10.0.0.1", "2001:db8::1"})
    void otherComputersAreRefusedEvenWithValidCredentials(String address) throws Exception {
        assertLocalOnly(perform(authorized().with(request -> {
            request.setRemoteAddr(address);
            return request;
        })));
    }

    /** The future gateway runs on the same computer, but it adds these headers. */
    @ParameterizedTest
    @CsvSource({"X-Forwarded-For, 127.0.0.1", "X-Forwarded-Host, localhost", "Forwarded, for=127.0.0.1", "Via, 1.1 gw"})
    void proxiedRequestsAreRefusedEvenWithValidCredentials(String header, String value) throws Exception {
        assertLocalOnly(perform(authorized().header(header, value)));
    }

    @Test
    void requestsForAnotherHostNameAreRefused() throws Exception {
        assertLocalOnly(perform(authorized().with(request -> {
            request.setServerName("attacker.example");
            return request;
        })));
    }

    @Test
    void unprotectedFunctionsNeedNoCredentials() throws Exception {
        assertThat(perform(get("/open")).getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "change-me", "0123456789abcdef0123456789abcde", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void enabledServiceDoesNotStartWithAWeakPassword(String password) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues("payengine.operator.enabled=true", "payengine.operator.name=alex");
        if (password != null) {
            runner = runner.withPropertyValues("payengine.operator.password=" + password);
        }

        runner.run(context -> assertThat(context).getFailure().rootCause()
                .hasMessageContaining("payengine.operator.password must be"));
    }

    @Test
    void passwordIsNotPartOfTheTextForm() {
        assertThat(new OperatorProperties(true, "alex", PASSWORD).toString()).doesNotContain(PASSWORD);
    }

    private static MockHttpServletRequestBuilder authorized() {
        return post("/protected").header("Authorization", basic("alex:" + PASSWORD));
    }

    private static void assertLocalOnly(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("OPERATOR_ACCESS_LOCAL_ONLY");
    }

    private double denied() {
        return metrics.find("payengine.operator.access.denied").counters().stream()
                .mapToDouble(counter -> counter.count()).sum();
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    static String basic(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import(TestController.class)
    static class TestApplication {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OperatorProperties.class)
    static class PropertiesOnly {
    }

    @RestController
    static class TestController {

        @OperatorOnly
        @PostMapping("/protected")
        String act(Operator operator, @RequestBody(required = false) String body) {
            return operator.name();
        }

        @GetMapping("/open")
        String open() {
            return "open";
        }
    }
}
