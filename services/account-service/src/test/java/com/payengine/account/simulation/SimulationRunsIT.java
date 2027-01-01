package com.payengine.account.simulation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

import com.payengine.account.demo.DemoCleanerAccess;
import com.payengine.account.simulation.SimulationTestClient.Response;
import com.payengine.observability.Measurements;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Who can start what, how often, and what happens when something is interrupted. */
@SimulationTest
@Import(DemoCleanerAccess.class)
class SimulationRunsIT {

    private static final String REQUESTED = "payengine.simulations.requested";

    private static final String REFUSED = "payengine.simulations.refused";

    private static final String PAYMENTS = "/api/v1/payments";

    private static final String RUNS = "/api/v1/simulation-runs";

    @Autowired
    private SimulationTestClient lab;

    @Autowired
    private FakeServices services;

    @Autowired
    private SimulationTasks tasks;

    @Autowired
    private SimulationWorker worker;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private DemoCleanerAccess cleaner;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Measurements measurements;

    private UUID visitor;

    @BeforeEach
    void launch() {
        visitor = lab.newVisitor();
    }

    @Test
    void sameKeyStartsOneRunHoweverManyRequestsArrive() throws Exception {
        long requested = measurements.count(REQUESTED, "scenario", "duplicate-payment", "execution", "LIVE");

        List<Response> answers = together(8, i -> lab.start(visitor, "duplicate-payment", "one-key"));

        assertThat(answers).extracting(Response::status).containsOnlyOnce(202).contains(200);
        assertThat(answers).extracting(answer -> answer.<String>get("$.id")).containsOnly(
                answers.getFirst().<String>get("$.id"));
        assertThat(lab.read(visitor, RUNS).<Integer>get("$.totalElements")).isEqualTo(1);
        assertThat(measurements.count(REQUESTED, "scenario", "duplicate-payment", "execution", "LIVE"))
                .as("repetitions are not simulations").isEqualTo(requested + 1);
        lab.start(visitor, "payment-refund", "one-key").assertProblem(409, "IDEMPOTENCY_CONFLICT");
    }

    @Test
    void workspaceHasOneUnfinishedRun() throws Exception {
        List<Response> answers = together(8, i -> lab.start(visitor, "duplicate-payment"));

        assertThat(answers).extracting(Response::status).containsOnlyOnce(202);
        assertThat(answers).filteredOn(answer -> answer.status() != 202)
                .allSatisfy(answer -> answer.assertProblem(409, "SIMULATION_RUNNING"));
        assertThat(lab.read(visitor, "/api/v1/simulations").<String>get("$.unfinishedRunId")).isNotNull();

        lab.work(visitor);
        lab.start(visitor, "duplicate-payment").assertStatus(202);
    }

    @Test
    void visitorsShareFivePlacesAndWaitingRunsNeedNone() throws Exception {
        List<UUID> visitors = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            visitors.add(lab.anotherVisitor());
        }

        List<Response> answers = together(8, i -> lab.start(visitors.get(i), "lost-response"));

        assertThat(answers).filteredOn(answer -> answer.status() == 202).hasSize(5);
        assertThat(answers).filteredOn(answer -> answer.status() != 202)
                .allSatisfy(answer -> answer.assertProblem(503, "SIMULATION_CAPACITY_REACHED"));
        UUID refused = visitors.get(indexOf(answers, 503));
        assertThat(lab.read(refused, "/api/v1/simulations").<Integer>get("$.usedRuns"))
                .as("a refused start does not count").isZero();

        services.recover(false);
        lab.work(visitors.get(indexOf(answers, 202)));
        lab.start(refused, "lost-response").assertStatus(202);
    }

    @Test
    void numberOfRunsIsLimited() {
        lab.in(visitor, () -> jdbc.update("INSERT INTO workspace_usage (activity, used) VALUES ('SIMULATION', 19)"));

        lab.complete(visitor, "insufficient-balance").assertResult("PASSED");

        lab.start(visitor, "insufficient-balance").assertProblem(409, "DEMO_LIMIT_REACHED");
        assertThat(lab.read(visitor, "/api/v1/simulations").<Integer>get("$.usedRuns")).isEqualTo(20);
    }

    @Test
    void refusalsAndResultsAreMeasuredSeparately() {
        long unknown = measurements.count(REFUSED, "code", "SIMULATION_NOT_FOUND");
        long limited = measurements.count(REFUSED, "code", "DEMO_LIMIT_REACHED");
        String[] controlled = {"scenario", "lost-response", "execution", "CONTROLLED_FAILURE", "result"};
        long passed = timed(controlled, "PASSED");
        long inconclusive = timed(controlled, "INCONCLUSIVE");

        lab.start(visitor, "a-name-that-a-visitor-chose").assertStatus(404);
        services.usedPayments(100);
        lab.start(visitor, "lost-response").assertStatus(409);
        services.usedPayments(0);
        lab.complete(visitor, "lost-response").assertResult("PASSED");

        assertThat(measurements.count(REFUSED, "code", "SIMULATION_NOT_FOUND")).isEqualTo(unknown + 1);
        assertThat(measurements.count(REFUSED, "code", "DEMO_LIMIT_REACHED")).isEqualTo(limited + 1);
        assertThat(timed(controlled, "PASSED")).isEqualTo(passed + 1);
        assertThat(timed(controlled, "INCONCLUSIVE")).isEqualTo(inconclusive);
        assertThat(measurements.timed("payengine.simulations.duration", "scenario", "a-name-that-a-visitor-chose"))
                .isZero();

        double active = measurements.gauge("payengine.simulations.unfinished", "state", "ACTIVE");
        lab.start(visitor, "lost-response").assertStatus(202);
        assertThat(measurements.gauge("payengine.simulations.unfinished", "state", "ACTIVE")).isEqualTo(active + 1);
    }

    private long timed(String[] tags, String result) {
        String[] all = Arrays.copyOf(tags, tags.length + 1);
        all[tags.length] = result;
        return measurements.timed("payengine.simulations.duration", all);
    }

    @Test
    void visitorsPaymentLimitAppliesBeforeAndDuringARun() {
        services.usedPayments(96);
        Response refused = lab.start(visitor, "concurrent-payments").assertProblem(409, "DEMO_LIMIT_REACHED");
        assertThat(refused.<String>get("$.detail")).contains("needs 5", "4 are left");
        lab.complete(visitor, "duplicate-payment").assertResult("PASSED");

        // The visitor has paid in the meantime.
        String id = lab.start(visitor, "duplicate-payment").assertStatus(202).get("$.id");
        services.usedPayments(100);
        int sent = services.requests("POST", PAYMENTS).size();

        Response run = lab.finish(visitor, id).assertResult("INCONCLUSIVE");
        assertThat(run.<String>get("$.problem.code")).isEqualTo("PAYMENT_LIMIT_REACHED");
        assertThat(services.requests("POST", PAYMENTS)).hasSize(sent);
    }

    @Test
    void developmentCannotRunSimulations() {
        lab.start(WorkspaceContext.DEVELOPMENT, "duplicate-payment").assertProblem(409, "SIMULATION_NOT_ALLOWED");
        assertThat(lab.read(WorkspaceContext.DEVELOPMENT, "/api/v1/simulations")
                .<List<Boolean>>get("$.simulations[*].available")).hasSize(10).containsOnly(false);
        assertThatThrownBy(() -> lab.in(WorkspaceContext.DEVELOPMENT, () -> jdbc.update("""
                INSERT INTO simulation_runs (id, scenario, execution_type, idempotency_key, status, created_at,
                    next_attempt_at)
                VALUES (gen_random_uuid(), 'duplicate-payment', 'LIVE', 'k', 'CREATED', now(), now())
                """))).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_simulation_runs_not_in_development");
    }

    @Test
    void invalidRequestsAreRefused() {
        lab.start(visitor, "drop-tables").assertProblem(404, "SIMULATION_NOT_FOUND");
        lab.start(visitor, "duplicate-payment", "not a key").assertProblem(400, "VALIDATION_FAILED");
        lab.read(visitor, RUNS + "/{id}", UUID.randomUUID()).assertProblem(404, "SIMULATION_RUN_NOT_FOUND");
        lab.read(visitor, RUNS + "?size=51").assertProblem(400, "VALIDATION_FAILED");
        lab.read(visitor, "/api/v1/simulations/nothing").assertProblem(404, "SIMULATION_NOT_FOUND");
    }

    @Test
    void otherVisitorsSeeNothing() {
        String id = lab.complete(visitor, "duplicate-payment").get("$.id");
        UUID other = lab.anotherVisitor();

        lab.read(other, RUNS + "/{id}", id).assertProblem(404, "SIMULATION_RUN_NOT_FOUND");
        assertThat(lab.read(other, RUNS).<Integer>get("$.totalElements")).isZero();
        assertThat(lab.read(other, "/api/v1/simulations").<List<Object>>get("$.simulations[*].latestRun"))
                .containsOnlyNulls();
        assertThat(lab.read(visitor, "/api/v1/simulations").<String>get("$.simulations[0].latestRun.id"))
                .isEqualTo(id);
    }

    @Test
    void historyIsDividedIntoPages() {
        for (int i = 0; i < 3; i++) {
            lab.complete(visitor, "financial-integrity");
        }

        Response page = lab.read(visitor, RUNS + "?page=1&size=2").assertStatus(200);

        assertThat(page.<List<Object>>get("$.content")).hasSize(1);
        assertThat(page.<Integer>get("$.totalElements")).isEqualTo(3);
        assertThat(page.<Integer>get("$.totalPages")).isEqualTo(2);
    }

    /** The state is the same as if the worker had stopped right after the service had acted. */
    @ParameterizedTest
    @ValueSource(strings = {"/internal/v1/demo-allowance/.*", "/internal/v1/workspaces/.*",
            "/internal/v1/ledger/deposits", PAYMENTS, "/api/v1/payments/.*/refund"})
    void lostAnswerIsRepeatedWithoutASecondEffect(String path) {
        int[] lost = {0};
        services.loseAnswerWhen(request -> !request.method().equals("GET") && request.path().matches(path)
                && lost[0]++ == 0);

        Response run = lab.complete(visitor, "payment-refund").assertResult("PASSED");

        assertThat(lost[0]).isPositive();
        assertThat(run.sourceBalances()).containsExactly(500.0, 300.0, 500.0);
        assertThat(services.payments(lab.lab(visitor))).isEqualTo(1);
        assertThat(services.reserved(visitor)).isEqualTo(1);
    }

    @Test
    void anotherWorkerContinuesAfterARestart() {
        String id = lab.start(visitor, "lost-response").assertStatus(202).get("$.id");
        services.recover(false);
        lab.work(visitor);
        // The first process claims the run once more and then disappears without a word.
        makeDue();
        SimulationTask abandoned = tasks.claimNext().orElseThrow();
        assertThat(tasks.claimNext()).as("while the lease lasts").isEmpty();

        services.recover(true);
        Response run = lab.finish(visitor, id).assertResult("PASSED");

        assertThat(services.requests("POST", PAYMENTS)).hasSize(1);
        assertThat(services.requests("POST", "/internal/v1/ledger/deposits")).hasSize(1);
        worker.execute(abandoned);
        assertThat(lab.run(visitor, id).body()).as("the late worker changes nothing").isEqualTo(run.body());
    }

    @Test
    void lateWorkerCannotRecordAnything() {
        lab.start(visitor, "duplicate-payment").assertStatus(202);
        SimulationTask late = tasks.claimNext().orElseThrow();
        makeDue();
        SimulationTask current = tasks.claimNext().orElseThrow();

        lab.in(visitor, () -> {
            assertThatThrownBy(() -> tasks.record(late, "step", null, 1)).isInstanceOf(LeaseLostException.class);
            assertThatThrownBy(() -> tasks.changeStatus(late, SimulationStatus.PREPARING, null))
                    .isInstanceOf(LeaseLostException.class);
            assertThat(tasks.finish(late, SimulationStatus.PASSED, null)).isFalse();
            assertThat(tasks.findOutcomes(current)).isEmpty();
            return null;
        });
    }

    @Test
    void unavailableServiceNeverLooksLikeASuccess() {
        services.failWhen(request -> request.path().startsWith("/internal/v1/demo-allowance"));
        lab.start(visitor, "duplicate-payment").assertProblem(503, "SIMULATION_SERVICE_UNAVAILABLE");
        services.failWhen(request -> false);

        String id = lab.start(visitor, "duplicate-payment").assertStatus(202).get("$.id");
        services.failWhen(request -> request.path().startsWith("/api/v1/ledger"));
        lab.work(visitor);
        assertThat(lab.run(visitor, id).<Object>get("$.completedAt")).isNull();
        lab.in(visitor, () -> jdbc.update("UPDATE simulation_runs SET created_at = created_at - INTERVAL '11 minutes'"));

        Response run = lab.finish(visitor, id).assertResult("INCONCLUSIVE");

        assertThat(run.<String>get("$.problem.code")).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(run.body()).doesNotContain("LEDGER_HTTP_503", "Exception");
    }

    @Test
    void recoveryThatTakesTooLongIsInconclusive() {
        services.recover(false);
        String id = lab.start(visitor, "lost-response").get("$.id");
        lab.work(visitor);
        lab.run(visitor, id).assertResult("PENDING_RECOVERY");
        // Nothing may begin in the meantime, because the money may have moved.
        lab.start(visitor, "duplicate-payment").assertProblem(409, "SIMULATION_RUNNING");
        lab.in(visitor, () -> jdbc.update("UPDATE simulation_runs SET created_at = created_at - INTERVAL '11 minutes'"));

        Response run = lab.finish(visitor, id).assertResult("INCONCLUSIVE");

        assertThat(run.<String>get("$.problem.code")).isEqualTo("TIMED_OUT");
    }

    @Test
    void finishedRunCannotChange() {
        String id = lab.complete(visitor, "duplicate-payment").get("$.id");

        assertThatThrownBy(() -> lab.in(visitor, () -> jdbc.update(
                "UPDATE simulation_runs SET status = 'FAILED' WHERE id = ?", UUID.fromString(id))))
                .hasMessageContaining("is finished");
    }

    @Test
    void visitorLeavesDuringARunAndEverythingIsRemovedLater() {
        services.recover(false);
        String id = lab.start(visitor, "lost-response").get("$.id");
        lab.work(visitor);
        UUID second = lab.lab(visitor);
        cleaner.register(visitor);

        cleaner.end(visitor);

        assertThat(workspaces.find(second)).isEqualTo(State.RETIRED);
        assertThat(services.requests("POST", "/internal/v1/workspaces/" + second + "/retirement")).hasSize(5);
        lab.start(visitor, "duplicate-payment").assertProblem(409, "SIMULATION_RUNNING");
        openWallets(second);
        cleaner.remove(visitor);
        assertThat(workspaces.find(visitor)).as("with an unfinished run").isEqualTo(State.RETIRED);

        Response run = lab.finish(visitor, id).assertResult("INCONCLUSIVE");
        assertThat(run.<String>get("$.problem.code")).isEqualTo("WORKSPACE_ENDED");
        lab.start(visitor, "duplicate-payment").assertProblem(409, "WORKSPACE_ENDED");
        cleaner.remove(visitor);

        assertThat(workspaces.find(visitor)).isEqualTo(State.PURGED);
        assertThat(workspaces.find(second)).isEqualTo(State.PURGED);
        assertThat(WorkspaceContext.acrossAll(() -> jdbc.queryForObject("SELECT count(*) FROM simulation_steps "
                + "WHERE workspace_id = ?", Integer.class, visitor))).isZero();
    }

    private void openWallets(UUID workspace) {
        lab.in(workspace, () -> jdbc.update(
                "UPDATE wallet_requests SET completed_at = now(), next_attempt_at = NULL"));
    }

    private void makeDue() {
        lab.in(visitor, () -> jdbc.update("UPDATE simulation_runs SET next_attempt_at = now() - INTERVAL '1 second'"));
    }

    private static int indexOf(List<Response> answers, int status) {
        return answers.stream().map(Response::status).toList().indexOf(status);
    }

    private static <T> List<T> together(int count, IntFunction<T> action) throws Exception {
        CountDownLatch ready = new CountDownLatch(count);
        try (ExecutorService threads = Executors.newFixedThreadPool(count)) {
            List<Future<T>> results = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int number = i;
                results.add(threads.submit(() -> {
                    ready.countDown();
                    ready.await();
                    return action.apply(number);
                }));
            }
            List<T> all = new ArrayList<>();
            for (Future<T> result : results) {
                all.add(result.get());
            }
            return all;
        }
    }
}
