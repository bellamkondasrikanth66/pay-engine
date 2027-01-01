package com.payengine.payment.payment;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** What one visitor of the demo can pay. */
@IntegrationTest
@TestPropertySource(properties = "DEMO_MAX_PAYMENTS=3")
class DemoPaymentLimitsIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private Workspaces workspaces;

    private final UUID workspace = UUID.randomUUID();

    private UUID source;

    private UUID destination;

    @BeforeEach
    void register() {
        payments.reset();
        workspaces.register(workspace);
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @Test
    void amountIsLimited() {
        Response refused = pay("api-gateway", newKey(), "10000.01");

        refused.assertProblem(409, "DEMO_LIMIT_REACHED");
        assertThat(refused.body()).contains("at most $10,000.00");
        pay("api-gateway", newKey(), "10000.00").assertStatus(201, "COMPLETED");
        payments.pay("10000.01").assertStatus(201, "COMPLETED");
    }

    @Test
    void simultaneousPaymentsCannotExceedTheLimit() throws Exception {
        List<Integer> statuses = Concurrently.run(8, i -> pay("api-gateway", newKey(), "1.00").status());

        assertThat(statuses).filteredOn(status -> status == 201).hasSize(3);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(5);
        Response list = payments.perform(as("api-gateway", get("/api/v1/payments")));
        assertThat(list.<Integer>get("$.totalElements")).as("refused payments are not stored").isEqualTo(3);
    }

    @Test
    void repetitionsAndSamplePaymentsDoNotCount() {
        for (int i = 0; i < 5; i++) {
            pay("account-service", newKey(), "1.00").assertStatus(201, "COMPLETED");
        }
        String key = newKey();
        pay("api-gateway", key, "1.00").assertStatus(201, "COMPLETED");
        for (int i = 0; i < 5; i++) {
            pay("api-gateway", key, "1.00").assertStatus(200, "COMPLETED");
        }
        pay("api-gateway", newKey(), "1.00").assertStatus(201, "COMPLETED");
        pay("api-gateway", newKey(), "1.00").assertStatus(201, "COMPLETED");
        pay("api-gateway", newKey(), "1.00").assertProblem(409, "DEMO_LIMIT_REACHED");
        pay("api-gateway", key, "1.00").assertStatus(200, "COMPLETED");
    }

    @Test
    void nothingBeginsInARetiredWorkspace() {
        workspaces.retire(workspace);

        pay("api-gateway", newKey(), "1.00").assertProblem(409, "WORKSPACE_ENDED");
    }

    @Test
    void simulationTakesItsPaymentsFromTheAllowanceOnce() {
        UUID run = UUID.randomUUID();
        pay("api-gateway", newKey(), "1.00").assertStatus(201, "COMPLETED");

        assertThat(reserve("account-service", run, 2).status()).isEqualTo(204);
        assertThat(reserve("account-service", run, 2).status()).as("repeated").isEqualTo(204);

        Response allowance = payments.perform(as("account-service", get("/internal/v1/demo-allowance")));
        assertThat(allowance.<Integer>get("$.maxPayments")).isEqualTo(3);
        assertThat(allowance.<Integer>get("$.usedPayments")).isEqualTo(3);
        pay("api-gateway", newKey(), "1.00").assertProblem(409, "DEMO_LIMIT_REACHED");
    }

    @Test
    void simulationThatNeedsTooMuchGetsNothing() {
        pay("api-gateway", newKey(), "1.00").assertStatus(201, "COMPLETED");
        UUID run = UUID.randomUUID();

        reserve("account-service", run, 3).assertProblem(409, "DEMO_LIMIT_REACHED");

        assertThat(reserve("account-service", run, 2).status()).as("nothing was remembered").isEqualTo(204);
        assertThat(reserve("account-service", UUID.randomUUID(), 6).status()).isEqualTo(400);
    }

    @Test
    void simultaneousSimulationsCannotExceedTheLimit() throws Exception {
        List<Integer> statuses = Concurrently.run(6,
                i -> reserve("account-service", UUID.randomUUID(), 2).status());

        assertThat(statuses).filteredOn(status -> status == 204).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(5);
    }

    @Test
    void clientsCannotReachTheAllowance() {
        assertThat(reserve("api-gateway", UUID.randomUUID(), 1).status()).isEqualTo(403);
    }

    private Response reserve(String caller, UUID run, int count) {
        return payments.send(as(caller, put("/internal/v1/demo-allowance/simulations/{run}", run)),
                "{\"payments\": " + count + "}");
    }

    private Response pay(String caller, String key, String amount) {
        return payments.send(as(caller, post("/api/v1/payments").header("Idempotency-Key", key)),
                body(source, destination, amount));
    }

    private MockHttpServletRequestBuilder as(String caller,
            MockHttpServletRequestBuilder request) {
        String secret = "test-only-0123456789-"
                + (caller.equals("api-gateway") ? "API_GATEWAY" : "ACCOUNT") + "_SERVICE_SECRET";
        return request.header("X-Workspace-Id", workspace).header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString((caller + ":" + secret).getBytes()));
    }
}
