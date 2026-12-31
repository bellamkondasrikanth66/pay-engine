package com.payengine.reconciliation.run;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.support.Concurrently;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/** Several instances work on the same database. Only one of them may carry out a run. */
@IntegrationTest
class RunCoordinationIT {

    @Autowired
    private RunStore runs;

    @Autowired
    private RunWorker worker;

    @Autowired
    private RunPlanner planner;

    @Autowired
    private RunProperties properties;

    @Autowired
    private Workspaces workspaces;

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
        Instant longAgo = clock.instant().minus(Duration.ofDays(1));
        IntStream.range(0, 7).forEach(i -> {
            TestPayment payment = TestPayment.completed("200.00", longAgo.plusSeconds(i));
            sources.put(payment.snapshot());
            sources.put(payment.transfer());
        });
    }

    @Test
    void onlyOneOfManyRequestedRunsIsCreated() throws Exception {
        List<Optional<UUID>> created = Concurrently.run(5,
                i -> runs.create(i % 2 == 0 ? RunType.FULL : RunType.INCREMENTAL, null, null));

        assertThat(created).filteredOn(Optional::isPresent).hasSize(1);
        assertThat(database.count("reconciliation_runs", "TRUE")).isOne();
    }

    @Test
    void onlyOneOfManyWorkersCarriesOutARun() throws Exception {
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();

        Concurrently.run(4, i -> {
            worker.work();
            return i;
        });

        ReconciliationRun run = runs.find(id).orElseThrow();
        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.matched()).isEqualTo(14);
        assertThat(sources.requests("/payments/verification?")).hasSize(3);
    }

    @Test
    void runIsNotTakenWhileItsWorkerIsActive() {
        runs.create(RunType.FULL, null, null).orElseThrow();
        ReconciliationRun claimed = runs.claim().orElseThrow();

        clock.advance(properties.leaseDuration().minusSeconds(1));
        assertThat(runs.claim()).isEmpty();
        runs.renewLease(claimed);
        clock.advance(properties.leaseDuration().minusSeconds(1));
        assertThat(runs.claim()).isEmpty();
    }

    @Test
    void anotherWorkerContinuesWhereAStoppedOneWas() {
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        ReconciliationRun claimed = runs.claim().orElseThrow();
        // The worker stops after it has stored its first page.
        sources.reset();
        ReconciliationRun progress = runs.savePayments(claimed,
                List.of(TestPayment.of("1.00", PaymentStatus.REJECTED,
                        clock.instant().minusSeconds(3600)).snapshot()), null);
        assertThat(progress.phase()).isEqualTo(RunPhase.LEDGER_SCAN);

        clock.advance(properties.leaseDuration());
        worker.work();

        ReconciliationRun run = runs.find(id).orElseThrow();
        assertThat(run.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(run.paymentsScanned()).isOne();
        assertThat(sources.requests("/payments/verification?")).isEmpty();
    }

    @Test
    void workerThatLostItsLeaseCannotChangeAnything() {
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        ReconciliationRun stale = runs.claim().orElseThrow();
        clock.advance(properties.leaseDuration());
        ReconciliationRun current = runs.claim().orElseThrow();
        TestPayment payment = TestPayment.completed("5.00", clock.instant());

        assertThatExceptionOfType(LeaseLostException.class)
                .isThrownBy(() -> runs.savePayments(stale, List.of(payment.snapshot()), null));
        assertThatExceptionOfType(LeaseLostException.class).isThrownBy(() -> runs.renewLease(stale));
        assertThatExceptionOfType(LeaseLostException.class).isThrownBy(() -> runs.interrupt(stale, "X", "x"));
        assertThatExceptionOfType(LeaseLostException.class).isThrownBy(() -> runs.complete(stale));

        assertThat(runs.find(id)).contains(current);
        assertThat(database.count("payment_snapshots", "payment_id = ?", payment.id)).isZero();
    }

    /** The other worker takes over while this one waits for an answer. */
    @Test
    void workerNoticesDuringItsWorkThatItWasReplaced() {
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        sources.beforeAnswer("/ledger/", () -> {
            clock.advance(properties.leaseDuration());
            assertThat(runs.claim()).isPresent();
        });

        worker.work();

        assertThat(runs.find(id).orElseThrow().status()).isEqualTo(RunStatus.RUNNING);
        assertThat(runs.find(id).orElseThrow().transactionsScanned()).isZero();
        clock.advance(properties.leaseDuration());
        worker.work();
        assertThat(runs.find(id).orElseThrow().result()).isEqualTo(RunResult.CLEAN);
        assertThat(runs.find(id).orElseThrow().matched()).isEqualTo(14);
    }

    @Test
    void runThatKeepsStoppingItsWorkerEnds() {
        UUID id = runs.create(RunType.FULL, null, null).orElseThrow();
        for (int i = 0; i < properties.maxAttempts(); i++) {
            assertThat(runs.claim()).isPresent();
            clock.advance(properties.leaseDuration());
        }

        worker.work();

        assertThat(runs.find(id).orElseThrow().status()).isEqualTo(RunStatus.FAILED);
        assertThat(runs.find(id).orElseThrow().errorCode()).isEqualTo("WORKER_STOPPED");
        assertThat(runs.create(RunType.FULL, null, null)).as("a new run is possible").isPresent();
    }

    @Test
    void scheduleRequestsEachRunOnce() throws Exception {
        plan();
        assertThat(types()).containsExactly("FULL");
        worker.work();

        plan();
        clock.advance(properties.incrementalInterval().minusSeconds(1));
        plan();
        assertThat(types()).as("nothing is due").containsExactly("FULL");

        clock.advance(Duration.ofSeconds(1));
        plan();
        assertThat(types()).containsExactly("FULL", "INCREMENTAL");
        plan();
        assertThat(types()).as("while a run is active").hasSize(2);
        worker.work();

        clock.advance(properties.fullInterval());
        plan();
        assertThat(types()).containsExactly("FULL", "INCREMENTAL", "FULL");
    }

    /** Otherwise it would find the first records too recent to judge, and the next one is a day later. */
    @Test
    void newWorkspaceIsVerifiedWhenItsRecordsAreOldEnough() throws Exception {
        UUID workspace = UUID.randomUUID();
        workspaces.register(workspace);
        plan();
        assertThat(types(workspace)).isEmpty();

        clock.advance(properties.minimumWorkspaceAge().plusSeconds(1));
        plan();
        assertThat(types(workspace)).containsExactly("FULL");
    }

    private void plan() throws Exception {
        Concurrently.run(3, i -> {
            planner.requestDueRuns();
            return i;
        });
    }

    private List<String> types(UUID workspace) {
        return database.asServiceIn(workspace).queryForList("SELECT run_type FROM reconciliation_runs", String.class);
    }

    private List<String> types() {
        return database.asOwner().queryForList("SELECT run_type FROM reconciliation_runs ORDER BY created_at",
                String.class);
    }
}
