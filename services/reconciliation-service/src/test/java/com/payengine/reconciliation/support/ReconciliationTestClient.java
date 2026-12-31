package com.payengine.reconciliation.support;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Calls the reconciliation API the way a client would. */
@TestComponent
public class ReconciliationTestClient {

    static final String OPERATOR = "test-operator";

    static final String OPERATOR_PASSWORD = "only-for-tests-0123456789abcdefghij";

    private static final String PATH = "/api/v1/reconciliation";

    private final MockMvc mvc;

    ReconciliationTestClient(MockMvc mvc) {
        this.mvc = mvc;
    }

    public Response startRun(String type) {
        return startRun(UUID.randomUUID(), type, "Test");
    }

    public Response startRun(UUID actionId, String type, String reason) {
        return send(asOperator(post(PATH + "/runs")), """
                {"actionId": "%s", "type": "%s", "reason": "%s"}
                """.formatted(actionId, type, reason));
    }

    /** Sends an operator's action on a case with a new action ID. */
    public Response act(String caseId, String action) {
        return act(caseId, action, UUID.randomUUID(), "Checked the records");
    }

    /** Decisions refer to the current version of the case. */
    public Response act(String caseId, String action, UUID actionId, String reason) {
        Integer version = action.equals("investigation") || action.equals("acknowledgement")
                ? read("/cases/{id}", caseId).<Integer>get("$.version") : null;
        return act(caseId, action, actionId, reason, version);
    }

    /** @param version null for actions that do not depend on one */
    public Response act(String caseId, String action, UUID actionId, String reason, Integer version) {
        return send(asOperator(post(PATH + "/cases/{id}/" + action, caseId)), """
                {"actionId": "%s", %s"reason": "%s"}
                """.formatted(actionId, version == null ? "" : "\"version\": " + version + ", ", reason));
    }

    /** @param testRunId the evidence */
    public Response classify(String caseId, UUID actionId, int version, UUID testRunId, String reason) {
        return send(asOperator(post(PATH + "/cases/{id}/test-artifact", caseId)), """
                {"actionId": "%s", "version": %d, "testRunId": "%s", "reason": "%s"}
                """.formatted(actionId, version, testRunId, reason));
    }

    /** @param path below the common start of all paths */
    public Response read(String path, Object... variables) {
        return perform(get(PATH + path, variables));
    }

    public static MockHttpServletRequestBuilder asOperator(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                (OPERATOR + ":" + OPERATOR_PASSWORD).getBytes(StandardCharsets.UTF_8)));
    }

    public Response send(MockHttpServletRequestBuilder request, String body) {
        return perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    public Response perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(),
                    response.getHeader("Idempotent-Replayed"), response.getHeader("Location"),
                    response.getHeader("X-Correlation-Id"));
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Response(int status, String body, String replayed, String location, String correlationId) {

        public <T> T get(String path) {
            return JsonPath.read(body, path);
        }

        public Response assertStatus(int expected) {
            assertThat(status).as(body).isEqualTo(expected);
            return this;
        }

        public Response assertProblem(int expected, String code) {
            assertStatus(expected);
            assertThat(this.<String>get("$.code")).isEqualTo(code);
            return this;
        }
    }
}
