package com.payengine.account.simulation;

import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.jayway.jsonpath.JsonPath;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Uses the API like the gateway does for a visitor, and lets runs be executed. */
@TestComponent
class SimulationTestClient {

    private final MockMvc mvc;

    private final Workspaces workspaces;

    private final SimulationWorker worker;

    private final JdbcTemplate jdbc;

    private final FakeServices services;

    SimulationTestClient(MockMvc mvc, Workspaces workspaces, SimulationWorker worker, JdbcTemplate jdbc,
            FakeServices services) {
        this.mvc = mvc;
        this.workspaces = workspaces;
        this.worker = worker;
        this.jdbc = jdbc;
        this.services = services;
    }

    /** Finishes what earlier tests have left, and prepares a workspace. */
    UUID newVisitor() {
        WorkspaceContext.acrossAll(() -> jdbc.update("UPDATE simulation_runs SET status = 'INCONCLUSIVE', "
                + "completed_at = now(), next_attempt_at = NULL WHERE completed_at IS NULL"));
        services.reset();
        return anotherVisitor();
    }

    UUID anotherVisitor() {
        UUID workspace = UUID.randomUUID();
        workspaces.register(workspace);
        return workspace;
    }

    Response start(UUID workspace, String scenario) {
        return start(workspace, scenario, UUID.randomUUID().toString());
    }

    Response start(UUID workspace, String scenario, String key) {
        return perform(workspace, post("/api/v1/simulations/{id}/runs", scenario).header("Idempotency-Key", key));
    }

    Response read(UUID workspace, String path, Object... variables) {
        return perform(workspace, get(path, variables));
    }

    Response run(UUID workspace, String id) {
        return read(workspace, "/api/v1/simulation-runs/{id}", id).assertStatus(200);
    }

    /** Starts a run and lets workers take it over until it has a result. */
    Response complete(UUID workspace, String scenario) {
        String id = start(workspace, scenario).assertStatus(202).get("$.id");
        return finish(workspace, id);
    }

    Response finish(UUID workspace, String id) {
        for (int attempt = 0; attempt < 10; attempt++) {
            Response run = run(workspace, id);
            if (run.get("$.completedAt") != null) {
                return run;
            }
            work(workspace);
        }
        throw new AssertionError("Not finished: " + run(workspace, id).body());
    }

    /** One attempt of a worker, without waiting until the run is due. */
    void work(UUID workspace) {
        in(workspace, () -> jdbc.update("UPDATE simulation_runs SET next_attempt_at = now() - INTERVAL '1 second' "
                + "WHERE completed_at IS NULL"));
        assertThat(worker.runNext()).isTrue();
    }

    UUID lab(UUID workspace) {
        return in(workspace, () -> jdbc.queryForObject("SELECT lab_id FROM simulation_labs", UUID.class));
    }

    <T> T in(UUID workspace, Supplier<T> query) {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            return query.get();
        }
    }

    private Response perform(UUID workspace, MockHttpServletRequestBuilder request) {
        String credentials = "api-gateway:test-only-0123456789-API_GATEWAY_SERVICE_SECRET";
        try {
            MockHttpServletResponse response = mvc.perform(request.header("X-Workspace-Id", workspace)
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes())))
                    .andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(),
                    response.getHeader("Idempotent-Replayed"));
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    record Response(int status, String body, String replayed) {

        <T> T get(String path) {
            return JsonPath.read(body, path);
        }

        Response assertStatus(int expected) {
            assertThat(status).as(body).isEqualTo(expected);
            return this;
        }

        Response assertProblem(int expected, String code) {
            assertStatus(expected);
            assertThat(this.<String>get("$.code")).isEqualTo(code);
            return this;
        }

        Response assertResult(String expected) {
            assertThat(this.<String>get("$.status")).as(body).isEqualTo(expected);
            return this;
        }

        List<String> contradictions() {
            return get("$.evidence.expectations[?(@.outcome == 'CONTRADICTED')].title");
        }

        List<String> steps() {
            return get("$.steps[*].title");
        }

        /** For example 500.0 to 400.0, of the paying account. */
        List<Double> sourceBalances() {
            return get("$.evidence.balances[*].source");
        }
    }
}
