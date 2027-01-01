package com.payengine.account.demo;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import com.payengine.observability.Measurements;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who gets which workspace, and for how long. */
@DemoTest
class DemoWorkspacesIT {

    private static final String LAUNCHES = "/internal/v1/demo-workspaces/launches/";

    @Autowired
    private DemoWorkspaces registry;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Measurements measurements;

    @BeforeEach
    void startWithoutWorkspaces() {
        jdbc.update("DELETE FROM demo_workspaces");
    }

    @Test
    void repeatedLaunchFindsTheSameWorkspace() throws Exception {
        String key = key();

        List<DemoWorkspace> launched = atOnce(8, () -> registry.launch(key));

        assertThat(launched).extracting(DemoWorkspace::id).containsOnly(launched.getFirst().id());
        assertThat(registry.findLaunch(key)).contains(launched.getFirst());
        assertThat(registry.findLaunch(key())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_workspaces", Integer.class)).isEqualTo(1);
    }

    @Test
    void newWorkspaceIsNotReadyAndHasTwoEnds() {
        DemoWorkspace workspace = registry.launch(key());

        assertThat(workspace.status()).isEqualTo(DemoStatus.PROVISIONING);
        assertThat(workspace.stage()).isEqualTo(DemoStage.REGISTRATION);
        assertThat(workspace.generation()).isEqualTo(1);
        assertThat(workspace.expiresAt()).isEqualTo(workspace.createdAt().plus(Duration.ofMinutes(30)));
        assertThat(workspace.endsAt()).isEqualTo(workspace.createdAt().plus(Duration.ofHours(2)));
    }

    /** Otherwise the key would be a second, longer lasting way into a workspace. */
    @Test
    void launchCannotBeRepeatedLaterOrAfterItsEnd() {
        String old = key();
        jdbc.update("UPDATE demo_workspaces SET created_at = created_at - INTERVAL '6 minutes' WHERE id = ?",
                registry.launch(old).id());
        String left = key();
        registry.retire(registry.launch(left).id());

        for (String key : List.of(old, left)) {
            assertThatThrownBy(() -> registry.launch(key)).extracting("code").isEqualTo("LAUNCH_OUTDATED");
        }
    }

    @Test
    void simultaneousLaunchesNeverExceedTheCapacity() throws Exception {
        long requested = measurements.count("payengine.demo.workspaces.requested", "origin", "LAUNCH");
        long refused = measurements.count("payengine.demo.workspaces.refused");

        List<Object> results = atOnce(15, () -> attempt(() -> registry.launch(key())));

        assertThat(results).filteredOn(DemoWorkspace.class::isInstance).hasSize(10);
        assertThat(results).filteredOn("DEMO_CAPACITY_REACHED"::equals).hasSize(5);
        assertThat(measurements.count("payengine.demo.workspaces.requested", "origin", "LAUNCH"))
                .isEqualTo(requested + 10);
        assertThat(measurements.count("payengine.demo.workspaces.refused")).isEqualTo(refused + 5);
        assertThat(measurements.gauge("payengine.demo.workspaces.active", "state", "PREPARING")).isEqualTo(10);
        assertThat(measurements.gauge("payengine.demo.workspaces.limit", "kind", "ACTIVE")).isEqualTo(10);
        mvc.perform(put(LAUNCHES + key()).with(caller("api-gateway")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEMO_CAPACITY_REACHED"))
                .andExpect(jsonPath("$.detail")
                        .value("All demo workspaces are currently in use. Please try again shortly."));
    }

    @Test
    void endedWorkspacesMakeRoomButTheirRecordsStillCount() {
        List<DemoWorkspace> active = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            active.add(registry.launch(key()));
        }
        // Expired by time alone, before any worker has noticed.
        expire(active.get(0).id());
        assertThat(registry.launch(key())).isNotNull();

        for (int i = 1; i <= 5; i++) {
            registry.retire(active.get(i).id());
            assertThat(registry.launch(key())).isNotNull();
        }
        registry.retire(active.get(6).id());
        assertThatThrownBy(() -> registry.launch(key())).as("16 are stored")
                .extracting("code").isEqualTo("DEMO_CAPACITY_REACHED");
    }

    @Test
    void visitorCanStayUntilTheLifetimeIsOver() {
        UUID id = registry.launch(key()).id();
        jdbc.update("UPDATE demo_workspaces SET expires_at = now() + INTERVAL '1 minute' WHERE id = ?", id);
        assertThat(registry.extend(id).expiresAt())
                .isCloseTo(Instant.now().plus(Duration.ofMinutes(30)), within(Duration.ofSeconds(10)));

        jdbc.update("UPDATE demo_workspaces SET expires_at = now() + INTERVAL '1 minute', "
                + "ends_at = now() + INTERVAL '5 minutes' WHERE id = ?", id);
        DemoWorkspace extended = registry.extend(id);
        assertThat(extended.expiresAt()).isEqualTo(extended.endsAt());
    }

    @Test
    void nothingBringsAnEndedWorkspaceBack() {
        UUID expired = registry.launch(key()).id();
        expire(expired);
        UUID left = registry.launch(key()).id();
        registry.retire(left);
        registry.retire(left);

        for (UUID id : List.of(expired, left)) {
            assertThat(registry.get(id).status()).isEqualTo(DemoStatus.ENDED);
            assertThatThrownBy(() -> registry.extend(id)).extracting("code").isEqualTo("WORKSPACE_ENDED");
            assertThatThrownBy(() -> registry.replace(id)).extracting("code").isEqualTo("WORKSPACE_ENDED");
        }
        assertThatThrownBy(() -> registry.extend(UUID.randomUUID())).extracting("code")
                .isEqualTo("WORKSPACE_NOT_FOUND");
    }

    @Test
    void resetCreatesOneNewWorkspaceEvenWhenAllAreInUse() throws Exception {
        for (int i = 0; i < 9; i++) {
            registry.launch(key());
        }
        DemoWorkspace first = registry.launch(key());

        List<DemoWorkspace> next = atOnce(6, () -> registry.replace(first.id()));

        assertThat(next).extracting(DemoWorkspace::id).containsOnly(next.getFirst().id()).doesNotContain(first.id());
        assertThat(next.getFirst().generation()).isEqualTo(2);
        assertThat(next.getFirst().endsAt()).as("a reset does not prolong the visit").isEqualTo(first.endsAt());
        assertThat(registry.get(first.id()).status()).isEqualTo(DemoStatus.ENDED);
    }

    @Test
    void onlyTheGatewayManagesWorkspaces() throws Exception {
        String key = key();
        mvc.perform(put(LAUNCHES + key).with(caller("payment-service"))).andExpect(status().isForbidden());
        mvc.perform(get(LAUNCHES + key).with(caller("api-gateway"))).andExpect(status().isNotFound());
        mvc.perform(put(LAUNCHES + key).with(caller("api-gateway"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROVISIONING"))
                .andExpect(jsonPath("$.generation").value(1));
        UUID id = registry.findLaunch(key).orElseThrow().id();
        mvc.perform(post("/internal/v1/demo-workspaces/" + id + "/extension").with(caller("api-gateway")))
                .andExpect(status().isOk());
        mvc.perform(post("/internal/v1/demo-workspaces/" + id + "/replacement").with(caller("api-gateway")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.generation").value(2));
        mvc.perform(post("/internal/v1/demo-workspaces/" + id + "/retirement").with(caller("api-gateway")))
                .andExpect(status().isNoContent());
        mvc.perform(get("/internal/v1/demo-workspaces/" + id).with(caller("api-gateway")))
                .andExpect(jsonPath("$.status").value("ENDED"));
    }

    static RequestPostProcessor caller(String service) {
        String secret = "test-only-0123456789-"
                + service.replace("-service", "").replace('-', '_').toUpperCase(Locale.ROOT) + "_SERVICE_SECRET";
        String credentials = Base64.getEncoder().encodeToString((service + ":" + secret).getBytes());
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Basic " + credentials);
            return request;
        };
    }

    static String key() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private static Object attempt(Supplier<Object> action) {
        try {
            return action.get();
        }
        catch (DemoWorkspaceException ex) {
            return ex.code();
        }
    }

    private void expire(UUID id) {
        jdbc.update("UPDATE demo_workspaces SET expires_at = now() - INTERVAL '1 second' WHERE id = ?", id);
    }

    private static <T> List<T> atOnce(int times, Callable<T> action) throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(times)) {
            List<T> results = new ArrayList<>();
            for (Future<T> result : threads.invokeAll(Collections.nCopies(times, action))) {
                results.add(result.get());
            }
            return results;
        }
    }
}
