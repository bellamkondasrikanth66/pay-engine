package com.payengine.account.demo;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.payengine.account.IntegrationTest;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static com.payengine.account.demo.DemoWorkspacesIT.caller;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** What one visitor can add to the database. */
@IntegrationTest
@TestPropertySource(properties = {"DEMO_MAX_CUSTOMERS=3", "DEMO_MAX_ACCOUNTS=2"})
class DemoLimitsIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Workspaces workspaces;

    private final UUID workspace = UUID.randomUUID();

    @BeforeEach
    void register() {
        workspaces.register(workspace);
    }

    @Test
    void simultaneousRequestsCannotExceedTheLimit() throws Exception {
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                answers.add(threads.submit(() -> createCustomer("api-gateway", workspace).getStatus()));
            }
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get());
            }
        }
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(3);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(5);

        MockHttpServletResponse refused = createCustomer("api-gateway", workspace);
        assertThat(refused.getContentAsString()).contains("DEMO_LIMIT_REACHED", "at most 3 new customers");
        UUID other = UUID.randomUUID();
        workspaces.register(other);
        assertThat(createCustomer("api-gateway", other).getStatus()).as("another visitor").isEqualTo(201);
        assertThat(createCustomer(null, WorkspaceContext.DEVELOPMENT).getStatus()).isEqualTo(201);
    }

    @Test
    void failedRequestsUseNothingUp() throws Exception {
        String customer = JsonPath.read(createCustomer("api-gateway", workspace).getContentAsString(), "$.id");

        for (int i = 0; i < 4; i++) {
            assertThat(openAccount(UUID.randomUUID().toString()).getStatus()).isEqualTo(404);
        }
        assertThat(openAccount(customer).getStatus()).isEqualTo(201);
        assertThat(openAccount(customer).getStatus()).isEqualTo(201);
        assertThat(openAccount(customer).getContentAsString()).contains("at most 2 new accounts");
    }

    @Test
    void nothingBeginsInARetiredWorkspace() throws Exception {
        workspaces.retire(workspace);

        MockHttpServletResponse refused = createCustomer("api-gateway", workspace);

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(refused.getContentAsString()).contains("WORKSPACE_ENDED");
    }

    private MockHttpServletResponse createCustomer(String caller, UUID workspace) throws Exception {
        var request = post("/api/v1/customers").contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstName\": \"Test\", \"lastName\": \"Person\", \"email\": \"" + UUID.randomUUID()
                        + "@example.com\"}");
        if (caller != null) {
            request.with(caller(caller)).header("X-Workspace-Id", workspace);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse openAccount(String customer) throws Exception {
        return mvc.perform(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON)
                .with(caller("api-gateway")).header("X-Workspace-Id", workspace)
                .content("{\"customerId\": \"" + customer + "\", \"accountType\": \"CHECKING\", \"currency\": \"USD\"}"))
                .andReturn().getResponse();
    }
}
