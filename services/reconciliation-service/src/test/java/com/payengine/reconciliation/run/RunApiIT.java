package com.payengine.reconciliation.run;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.support.Concurrently;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.ReconciliationTestClient.Response;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.reconciliation.support.TestReport;
import com.payengine.reconciliation.verification.Verifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class RunApiIT {

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private RunWorker worker;

    @Autowired
    private Verifier verifier;

    @Autowired
    private Projections projections;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    @BeforeEach
    void reset() {
        sources.reset();
        database.clear();
    }

    @Test
    void operatorRequestsARunAndReadsItsProgress() {
        Response requested = api.startRun("FULL").assertStatus(202);
        assertThat(requested.<String>get("$.status")).isEqualTo("REQUESTED");
        assertThat(requested.<String>get("$.requestedBy")).isEqualTo("test-operator");
        assertThat(requested.location()).endsWith("/runs/" + requested.get("$.id"));
        assertThat(requested.replayed()).isEqualTo("false");

        worker.work();

        Response finished = api.read("/runs/{id}", requested.<String>get("$.id")).assertStatus(200);
        assertThat(finished.<String>get("$.status")).isEqualTo("COMPLETED");
        assertThat(finished.<String>get("$.result")).isEqualTo("CLEAN");
        assertThat(finished.<Integer>get("$.counts.paymentsExamined")).isZero();
        assertThat(finished.<Integer>get("$.durationMs")).isZero();
        assertThat(finished.body()).doesNotContain("lease").doesNotContain("ursor");
    }

    @Test
    void repeatedRequestReturnsTheSameRun() throws Exception {
        UUID action = UUID.randomUUID();

        List<Response> responses = Concurrently.run(4, i -> api.startRun(action, "FULL", "Test"));

        assertThat(responses).allMatch(response -> response.status() == 202)
                .extracting(response -> response.<String>get("$.id"))
                .containsOnly(responses.getFirst().<String>get("$.id"));
        assertThat(responses).filteredOn(response -> response.replayed().equals("false")).hasSize(1);
        api.startRun(action, "INCREMENTAL", "Test").assertProblem(409, "OPERATOR_ACTION_CONFLICT");
        api.startRun(action, "FULL", "Another reason").assertProblem(409, "OPERATOR_ACTION_CONFLICT");
    }

    @Test
    void secondRunIsRefusedAndTheAttemptIsKept() {
        api.startRun("FULL").assertStatus(202);
        UUID action = UUID.randomUUID();

        api.startRun(action, "INCREMENTAL", "Impatient").assertProblem(409, "RUN_ALREADY_ACTIVE");
        worker.work();
        api.startRun(action, "INCREMENTAL", "Impatient").assertProblem(409, "RUN_ALREADY_ACTIVE");

        assertThat(database.asOwner().queryForList("SELECT operator || ' ' || outcome || ' ' || refusal_code "
                + "FROM operator_actions WHERE action_id = ?", String.class, action))
                .containsExactly("test-operator REFUSED RUN_ALREADY_ACTIVE");
        assertThat(database.count("reconciliation_runs", "TRUE")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"type\": \"FULL\"}",
            "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"type\": \"FULL\", \"reason\": \" \"}",
            "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"type\": \"ALL\", \"reason\": \"x\"}",
            "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"type\": \"FULL\", \"reason\": \"x\", "
                    + "\"operator\": \"mallory\"}", "not json"})
    void invalidRequestIsRefused(String body) {
        api.send(ReconciliationTestClient.asOperator(post("/api/v1/reconciliation/runs")), body)
                .assertProblem(400, "INVALID_RECONCILIATION_REQUEST");

        assertThat(database.count("reconciliation_runs", "TRUE")).isZero();
    }

    @Test
    void runsAreListedInPagesAndFiltered() {
        for (int i = 0; i < 3; i++) {
            api.startRun(i == 1 ? "INCREMENTAL" : "FULL").assertStatus(202);
            worker.work();
            clock.advance(Duration.ofMinutes(1));
        }

        Response firstPage = api.read("/runs?size=2").assertStatus(200);
        assertThat(firstPage.<List<String>>get("$.content[*].type")).containsExactly("FULL", "INCREMENTAL");
        assertThat(firstPage.<Integer>get("$.totalElements")).isEqualTo(3);
        assertThat(firstPage.<Integer>get("$.totalPages")).isEqualTo(2);
        assertThat(api.read("/runs?type=INCREMENTAL&status=COMPLETED&result=CLEAN&sort=createdAt,asc")
                .<List<String>>get("$.content[*].type")).containsExactly("INCREMENTAL");
        assertThat(api.read("/runs?to=" + clock.instant().minus(Duration.ofMinutes(3)).plusSeconds(1))
                .<Integer>get("$.totalElements")).isOne();
    }

    /** The result of a run describes the past. Whatever became known later counts as well. */
    @Test
    void summaryIsCleanOnlyWhileNothingIsOpen() {
        assertThat(isClean()).as("before the first run").isFalse();
        api.startRun("FULL").assertStatus(202);
        worker.work();
        assertThat(isClean()).isTrue();

        LedgerSnapshot deposit = TestPayment.deposit("100.00", clock.instant().minus(Duration.ofDays(1)));
        projections.saveFromEvent(deposit, UUID.randomUUID());
        assertThat(isClean()).as("with a record that waits for its verification").isFalse();
        verifier.verify(Subject.transaction(deposit.id()));

        assertThat(api.read("/summary").<String>get("$.latestRunResult")).isEqualTo("CLEAN");
        assertThat(isClean()).as("with an inconclusive record").isFalse();
        clock.advance(Duration.ofMinutes(1));
        api.startRun("FULL").assertStatus(202);
        worker.work();
        assertThat(api.read("/summary").<String>get("$.latestRunResult")).isEqualTo("DISCREPANCIES");
        assertThat(isClean()).isFalse();
    }

    @Test
    void testArtifactsAreNeverReportedAsClean() {
        api.startRun("FULL").assertStatus(202);
        worker.work();
        assertThat(isClean()).isTrue();
        LedgerSnapshot artifact = TestPayment.deposit("100.00", clock.instant().minus(Duration.ofDays(1)));
        projections.saveFromEvent(artifact, UUID.randomUUID());
        verifier.verify(Subject.transaction(artifact.id()));
        String caseId = api.read("/cases").get("$.content[0].id");
        api.classify(caseId, UUID.randomUUID(), 0, TestReport.register(database, TestReport.naming(artifact)),
                "Published by a restarted test instance").assertStatus(200);
        assertThat(isClean()).as("the latest run is older than the finding").isFalse();

        Response requested = api.startRun("FULL").assertStatus(202);
        worker.work();

        Response run = api.read("/runs/{id}", requested.<String>get("$.id"));
        assertThat(run.<String>get("$.result")).isEqualTo("ACKNOWLEDGED_EXCEPTIONS");
        assertThat(run.<Integer>get("$.counts.inconclusive")).isOne();
        assertThat(run.<Integer>get("$.acknowledgedFindings")).isOne();
        assertThat(isClean()).isFalse();
    }

    private boolean isClean() {
        return api.read("/summary").<Boolean>get("$.clean");
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=101", "page=-1", "sort=status", "type=ALL", "from=yesterday",
            "from=2026-01-02T00:00:00Z&to=2026-01-01T00:00:00Z"})
    void invalidFilterIsRefused(String query) {
        api.read("/runs?" + query).assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
    }

    @Test
    void unknownRunIsNotFound() {
        api.read("/runs/{id}", UUID.randomUUID()).assertProblem(404, "RUN_NOT_FOUND");
        api.read("/runs/1").assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
    }
}
