package com.payengine.fraud.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Calls the API the way the payment service and an operator would. */
@TestComponent
public class FraudTestClient {

    /** The points and thresholds that the first migration creates. */
    private static final Map<String, String> DEFAULTS = Map.of(
            "HIGH_TRANSACTION_AMOUNT", "50 {\"minimumAmount\": 5000.00}",
            "HARD_TRANSACTION_LIMIT", "100 {\"minimumAmount\": 10000.00}",
            "EXCESSIVE_PAYMENT_VELOCITY", "50 {\"maximumAttempts\": 5, \"windowSeconds\": 60}",
            "HIGH_ROLLING_VOLUME", "50 {\"maximumVolume\": 15000.00, \"windowSeconds\": 86400}",
            "MULTIPLE_BENEFICIARIES", "40 {\"maximumBeneficiaries\": 5, \"windowSeconds\": 600}",
            "REPEATED_PAYMENT_FAILURES", "40 {\"minimumFailures\": 3, \"windowSeconds\": 600}");

    private final MockMvc mvc;

    FraudTestClient(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** Assesses a new payment from the account to a new recipient. */
    public Response assess(UUID source, String amount) {
        return assess(source, UUID.randomUUID(), amount);
    }

    public Response assess(UUID source, UUID destination, String amount) {
        return assess(body(UUID.randomUUID(), source, destination, amount));
    }

    public Response assess(String body) {
        return send(post("/internal/v1/fraud/assessments"), body);
    }

    public static String body(UUID payment, UUID source, UUID destination, String amount) {
        return """
                {"paymentId": "%s", "sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %s,
                 "currency": "USD"}
                """.formatted(payment, source, destination, amount);
    }

    public Response rule(String code) {
        List<String> ids = read("/api/v1/fraud/rules").get("$[?(@.ruleCode == '" + code + "')].id");
        return read("/api/v1/fraud/rules/" + ids.getFirst());
    }

    /** Changes the current version of a rule. */
    public Response update(String code, String change) {
        Response rule = rule(code);
        return update(rule.get("$.id"), rule.get("$.currentVersion"), change);
    }

    public Response update(String ruleId, int expectedVersion, String change) {
        return send(patch("/api/v1/fraud/rules/{id}", ruleId), """
                {"expectedVersion": %d, "changeReason": "Test", %s}
                """.formatted(expectedVersion, change));
    }

    /** Gives every rule its default content again, as a new version. */
    public void restoreRules() {
        DEFAULTS.forEach((code, configuration) -> update(code, """
                "enabled": true, "riskPoints": %s, "configuration": %s
                """.formatted(configuration.split(" ", 2)[0], configuration.split(" ", 2)[1])).assertOk());
    }

    /** @param pathAndQuery used as it is, so it must already be encoded */
    public Response read(String pathAndQuery) {
        return perform(get(URI.create(pathAndQuery)));
    }

    public Response send(MockHttpServletRequestBuilder request, String body) {
        return perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    public Response perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(),
                    response.getHeader("X-Correlation-Id"));
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Response(int status, String body, String correlationId) {

        public <T> T get(String path) {
            return JsonPath.read(body, path);
        }

        public Response assertOk() {
            assertThat(status).as(body).isEqualTo(200);
            return this;
        }

        /** Checks the score and decision, and that exactly these rules were triggered. */
        public Response assertDecision(int score, String decision, String... rules) {
            assertOk();
            assertThat(this.<Integer>get("$.riskScore")).as(body).isEqualTo(score);
            assertThat(this.<String>get("$.decision")).isEqualTo(decision);
            assertThat(this.<List<String>>get("$.triggeredRules[*].ruleCode")).containsExactlyInAnyOrder(rules);
            return this;
        }

        public Response assertProblem(int expectedStatus, String expectedCode) {
            assertThat(status).as(body).isEqualTo(expectedStatus);
            assertThat(this.<String>get("$.code")).isEqualTo(expectedCode);
            return this;
        }

        public Map<String, Object> asMap() {
            return get("$");
        }
    }
}
