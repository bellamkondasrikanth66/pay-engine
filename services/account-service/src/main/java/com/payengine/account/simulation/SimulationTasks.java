package com.payengine.account.simulation;

import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The workers' side of the runs. Each method is a short transaction, so nothing is locked while a
 * service is called. A worker that stops loses its lease, and from then on it changes nothing.
 */
@Component
class SimulationTasks {

    private static final String CURRENT = " WHERE id = :id AND attempt_count = :attempt AND completed_at IS NULL";

    private final JdbcClient jdbc;

    private final TransactionTemplate transaction;

    private final JsonMapper json;

    private final SimulationProperties simulations;

    SimulationTasks(JdbcClient jdbc, PlatformTransactionManager transactionManager, JsonMapper json,
            SimulationProperties simulations) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        // Amounts are never read as floating-point numbers, and keep their two decimal places.
        this.json = json.rebuild().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
        this.simulations = simulations;
    }

    /** Takes the run that has been due for the longest time, in any workspace. */
    Optional<SimulationTask> claimNext() {
        Instant now = Instant.now();
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE simulation_runs
                SET attempt_count = attempt_count + 1, next_attempt_at = :leaseEnd,
                    started_at = COALESCE(started_at, :now)
                WHERE id = (
                    SELECT id FROM simulation_runs WHERE next_attempt_at <= :now
                    ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id, workspace_id, scenario, status, waiting_for, created_at, attempt_count,
                    trace_parent
                """)
                .param("leaseEnd", utc(now.plus(simulations.leaseDuration())))
                .param("now", utc(now))
                .query((row, number) -> new SimulationTask(row.getObject("id", UUID.class),
                        row.getObject("workspace_id", UUID.class), row.getString("scenario"),
                        SimulationStatus.valueOf(row.getString("status")), row.getString("waiting_for"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant(), row.getInt("attempt_count"),
                        row.getString("trace_parent")))
                .optional());
    }

    /** The outcomes of everything that earlier workers have done, by the name of the step. */
    Map<String, JsonNode> findOutcomes(SimulationTask task) {
        Map<String, JsonNode> outcomes = new HashMap<>();
        jdbc.sql("SELECT name, outcome FROM simulation_steps WHERE run_id = :id").param("id", task.id())
                .query(row -> {
                    String outcome = row.getString("outcome");
                    outcomes.put(row.getString("name"), outcome == null ? json.nullNode() : json.readTree(outcome));
                });
        return outcomes;
    }

    <T> T read(JsonNode outcome, Class<T> type) {
        return json.treeToValue(outcome, type);
    }

    /** @param waitingFor null unless the run has to wait */
    void changeStatus(SimulationTask task, SimulationStatus status, String waitingFor) {
        requireLease(jdbc.sql("UPDATE simulation_runs SET status = :status, waiting_for = :waitingFor, "
                + "next_attempt_at = :leaseEnd" + CURRENT)
                .param("status", status.name()).param("waitingFor", waitingFor, Types.VARCHAR)
                .param("leaseEnd", leaseEnd()).param("id", task.id()).param("attempt", task.attempt()).update());
    }

    void renewLease(SimulationTask task) {
        requireLease(jdbc.sql("UPDATE simulation_runs SET next_attempt_at = :leaseEnd" + CURRENT)
                .param("leaseEnd", leaseEnd()).param("id", task.id()).param("attempt", task.attempt()).update());
    }

    /**
     * Records something once. A second step with the same name changes nothing.
     *
     * @param step    null if the timeline should not show it
     * @param outcome null if nobody needs it later
     */
    JsonNode record(SimulationTask task, String name, SimulationStep step, Object outcome) {
        JsonNode stored = json.valueToTree(outcome);
        Instant now = Instant.now();
        transaction.executeWithoutResult(status -> {
            renewLease(task);
            // The update above keeps others away, so the next number is free.
            jdbc.sql("""
                    INSERT INTO simulation_steps (run_id, sequence, name, title, detail, source, occurred_at,
                        recorded_at, outcome)
                    SELECT :run, COALESCE(MAX(sequence), 0) + 1, :name, :title, :detail, :source, :occurredAt, :now,
                        CAST(:outcome AS jsonb)
                    FROM simulation_steps WHERE run_id = :run
                    ON CONFLICT (run_id, name) DO NOTHING
                    """)
                    .param("run", task.id())
                    .param("name", name)
                    .param("title", step == null ? null : step.title(), Types.VARCHAR)
                    .param("detail", step == null ? null : step.detail(), Types.VARCHAR)
                    .param("source", step == null ? null : step.source(), Types.VARCHAR)
                    .param("occurredAt", utc(step == null ? now : step.occurredAt()))
                    .param("now", utc(now))
                    .param("outcome", outcome == null ? null : json.writeValueAsString(stored), Types.VARCHAR)
                    .update();
        });
        return stored;
    }

    void saveEvidence(SimulationTask task, SimulationEvidence evidence) {
        requireLease(jdbc.sql("UPDATE simulation_runs SET evidence = CAST(:evidence AS jsonb), "
                + "next_attempt_at = :leaseEnd" + CURRENT)
                .param("evidence", json.writeValueAsString(evidence)).param("leaseEnd", leaseEnd())
                .param("id", task.id()).param("attempt", task.attempt()).update());
    }

    /** Lets another worker continue later. The status is only changed if the run has to wait for something. */
    void continueLater(SimulationTask task, Duration delay, String waitingFor, String error) {
        jdbc.sql("UPDATE simulation_runs SET next_attempt_at = :next, error_code = :error, "
                + "status = CASE WHEN CAST(:waitingFor AS text) IS NULL THEN status ELSE 'PENDING_RECOVERY' END, "
                + "waiting_for = COALESCE(:waitingFor, waiting_for)" + CURRENT)
                .param("next", utc(Instant.now().plus(delay))).param("error", error, Types.VARCHAR)
                .param("waitingFor", waitingFor, Types.VARCHAR)
                .param("id", task.id()).param("attempt", task.attempt()).update();
    }

    /** @param problem null if the expectations alone decided */
    boolean finish(SimulationTask task, SimulationStatus result, SimulationProblem problem) {
        if (!result.isFinal()) {
            throw new IllegalArgumentException(result + " is not a result");
        }
        return jdbc.sql("UPDATE simulation_runs SET status = :status, completed_at = :now, next_attempt_at = NULL, "
                + "waiting_for = NULL, error_code = :error" + CURRENT)
                .param("status", result.name()).param("now", utc(Instant.now()))
                .param("error", problem == null ? null : problem.name(), Types.VARCHAR)
                .param("id", task.id()).param("attempt", task.attempt()).update() == 1;
    }

    private OffsetDateTime leaseEnd() {
        return utc(Instant.now().plus(simulations.leaseDuration()));
    }

    private static void requireLease(int updated) {
        if (updated == 0) {
            throw new LeaseLostException();
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
