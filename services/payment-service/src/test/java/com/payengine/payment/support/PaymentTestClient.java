package com.payengine.payment.support;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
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

/** Calls the payment API the way a client would. */
@TestComponent
public class PaymentTestClient {

    static final String OPERATOR = "test-operator";

    static final String OPERATOR_PASSWORD = "only-for-tests-0123456789abcdefghij";

    private final MockMvc mvc;

    private final AccountServiceStub accounts;

    private final LedgerStub ledger;

    private final FraudServiceStub fraud;

    private final PaymentDatabase database;

    PaymentTestClient(MockMvc mvc, AccountServiceStub accounts, LedgerStub ledger, FraudServiceStub fraud,
            PaymentDatabase database) {
        this.mvc = mvc;
        this.accounts = accounts;
        this.ledger = ledger;
        this.fraud = fraud;
        this.database = database;
    }

    /** Undoes what earlier tests left behind. Call this before each test. */
    public void reset() {
        ledger.behaveNormally();
        fraud.behaveNormally();
        database.stopFailing();
        database.postponeUnfinishedWork();
    }

    /** Pays between two new active accounts. */
    public Response pay(String amount) {
        return pay(newKey(), body(accounts.openAccount(), accounts.openAccount(), amount));
    }

    public Response pay(String key, String body) {
        return send(post("/api/v1/payments").header("Idempotency-Key", key), body);
    }

    public Response refund(String paymentId) {
        return refund(newKey(), paymentId, "{\"reason\": \"Customer requested refund\"}");
    }

    public Response refund(String key, String paymentId, String body) {
        return send(post("/api/v1/payments/{id}/refund", paymentId).header("Idempotency-Key", key), body);
    }

    public Response read(String path, Object... variables) {
        return perform(get(path, variables));
    }

    /** Sends an operator's action with a new action ID. */
    public Response review(String paymentId, String action) {
        return review(paymentId, action, UUID.randomUUID(), "Checked by phone");
    }

    /** @param path the payment ID, or {@code refunds/} and the refund ID */
    public Response review(String path, String action, UUID actionId, String reason) {
        return send(asOperator(post("/internal/v1/reviews/" + path + "/" + action)), """
                {"actionId": "%s", "reason": "%s"}
                """.formatted(actionId, reason));
    }

    public Response readReview(String path, Object... variables) {
        return perform(asOperator(get("/internal/v1/reviews" + path, variables)));
    }

    public static MockHttpServletRequestBuilder asOperator(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                (OPERATOR + ":" + OPERATOR_PASSWORD).getBytes(StandardCharsets.UTF_8)));
    }

    public String status(String paymentId) {
        return read("/api/v1/payments/{id}", paymentId).get("$.status");
    }

    public List<String> history(String paymentId) {
        return read("/api/v1/payments/{id}/history", paymentId).get("$[*].newStatus");
    }

    public static String newKey() {
        return UUID.randomUUID().toString();
    }

    public static String body(UUID source, UUID destination, String amount) {
        return """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %s, "currency": "USD",
                 "description": "Payment for services"}
                """.formatted(source, destination, amount);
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

        public String id() {
            return get("$.id");
        }

        /** Checks the HTTP status and the status of the returned payment or refund. */
        public Response assertStatus(int expectedStatus, String expectedResourceStatus) {
            assertThat(status).as(body).isEqualTo(expectedStatus);
            assertThat(this.<String>get("$.status")).isEqualTo(expectedResourceStatus);
            return this;
        }

        public Response assertProblem(int expectedStatus, String expectedCode) {
            assertThat(status).as(body).isEqualTo(expectedStatus);
            assertThat(this.<String>get("$.code")).isEqualTo(expectedCode);
            return this;
        }
    }
}
