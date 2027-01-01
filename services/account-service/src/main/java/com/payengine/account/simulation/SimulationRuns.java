package com.payengine.account.simulation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.demo.DemoLabs;
import com.payengine.account.demo.DemoStepException;
import com.payengine.account.simulation.SimulationRunResponse.Problem;
import com.payengine.account.simulation.SimulationRunResponse.Step;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.access.DemoLimitException;
import com.payengine.workspace.access.DemoLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The visitors' side of the runs: starts and shows them. Workers execute them. */
@Service
class SimulationRuns {

    private static final Logger log = LoggerFactory.getLogger(SimulationRuns.class);

    static final String ACTIVITY = "SIMULATION";

    /** Any constant that nothing else in this database uses. */
    private static final long CAPACITY_LOCK = 7_291_002;

    private static final String SELECT = """
            SELECT id, scenario, execution_type, status, waiting_for, created_at, completed_at, error_code, evidence
            FROM simulation_runs\s""";

    private final JdbcClient jdbc;

    private final TransactionTemplate transaction;

    private final SimulationCatalog catalog;

    private final LabServices services;

    private final DemoLimits limits;

    private final DemoLabs labs;

    private final JsonMapper json;

    private final SimulationProperties simulations;

    private final SimulationMetrics metrics;

    private final Spans spans;

    SimulationRuns(JdbcClient jdbc, PlatformTransactionManager transactionManager, SimulationCatalog catalog,
            LabServices services, DemoLimits limits, DemoLabs labs, JsonMapper json,
            SimulationProperties simulations, SimulationMetrics metrics, Spans spans) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.catalog = catalog;
        this.services = services;
        this.limits = limits;
        this.labs = labs;
        this.json = json;
        this.simulations = simulations;
        this.metrics = metrics;
        this.spans = spans;
    }

    /**
     * Stores a run that a worker executes later. The same key returns the same run, however many
     * requests arrive at once.
     */
    StartedRun start(String scenario, String key) {
        try {
            return requireStart(scenario, key);
        }
        catch (SimulationException ex) {
            metrics.refused(ex.code());
            throw ex;
        }
        catch (DemoLimitException ex) {
            metrics.refused(ex.code());
            throw ex;
        }
    }

    private StartedRun requireStart(String scenario, String key) {
        if (WorkspaceContext.current().equals(WorkspaceContext.DEVELOPMENT)) {
            throw SimulationException.onlyInDemo();
        }
        SimulationDefinition definition = catalog.find(scenario).orElseThrow(SimulationException::unknownScenario);
        Optional<StartedRun> earlier = findStarted(key, definition);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        whyUnavailable(definition).ifPresent(reason -> {
            throw SimulationException.unavailable(reason);
        });
        requireAllowance(definition);
        StartedRun started = transaction.execute(status -> store(definition, key));
        if (!started.repeated()) {
            metrics.requested(definition);
            log.atInfo().addKeyValue("simulationId", started.run().id()).addKeyValue("scenario", scenario)
                    .log("Simulation requested");
        }
        return started;
    }

    /** Why a scenario cannot be started here, whatever the visitor has done so far. */
    Optional<String> whyUnavailable(SimulationDefinition definition) {
        if (WorkspaceContext.current().equals(WorkspaceContext.DEVELOPMENT)) {
            return Optional.of("Simulations run in demo workspaces only.");
        }
        if (!simulations.enabled()) {
            return Optional.of("Simulations are switched off at the moment.");
        }
        if (definition.executionType() == ExecutionType.CONTROLLED_FAILURE && !simulations.controlledFailures()) {
            return Optional.of("Controlled failures are switched off here. You can view the recorded demonstration.");
        }
        return Optional.empty();
    }

    /** Only to explain a refusal before anything begins. The worker reserves the payments, which is what counts. */
    private void requireAllowance(SimulationDefinition definition) {
        if (definition.payments() == 0) {
            return;
        }
        int left;
        try {
            left = services.paymentsLeft();
        }
        catch (DemoStepException ex) {
            log.atWarn().addKeyValue("reason", ex.code()).setCause(ex.getCause()).log("A simulation cannot start");
            throw SimulationException.serviceUnavailable();
        }
        if (left < definition.payments()) {
            throw SimulationException.notEnoughPayments(definition.payments(), left);
        }
    }

    private StartedRun store(SimulationDefinition definition, String key) {
        // One at a time. Otherwise several visitors could all see the last free place.
        jdbc.sql("SELECT pg_advisory_xact_lock(:lock)").param("lock", CAPACITY_LOCK).query((row, number) -> 1).single();
        Optional<StartedRun> earlier = findStarted(key, definition);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        findUnfinished().ifPresent(run -> {
            throw SimulationException.alreadyRunning();
        });
        // Also makes sure that the workspace is still in use, and keeps it so until the run is stored.
        limits.count(ACTIVITY, simulations.maxRuns(), "simulations");
        if (jdbc.sql("SELECT count_running_simulations()").query(Integer.class).single() >= simulations.maxRunning()) {
            log.warn("A simulation was refused, because too many are running");
            throw SimulationException.capacityReached();
        }
        labs.request();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO simulation_runs (id, scenario, execution_type, idempotency_key, status, created_at,
                    next_attempt_at, trace_parent)
                VALUES (:id, :scenario, :type, :key, 'CREATED', :now, :now, :cause)
                """)
                .param("id", id).param("scenario", definition.id()).param("type", definition.executionType().name())
                .param("key", key).param("now", now()).param("cause", spans.current(), Types.VARCHAR).update();
        return new StartedRun(get(id), false);
    }

    private Optional<StartedRun> findStarted(String key, SimulationDefinition definition) {
        Optional<UUID> id = jdbc.sql("SELECT id FROM simulation_runs WHERE idempotency_key = :key").param("key", key)
                .query(UUID.class).optional();
        return id.map(found -> {
            SimulationRunResponse run = get(found);
            if (!run.scenarioId().equals(definition.id())) {
                throw SimulationException.keyReused();
            }
            return new StartedRun(run, true);
        });
    }

    Optional<UUID> findUnfinished() {
        return jdbc.sql("SELECT id FROM simulation_runs WHERE completed_at IS NULL").query(UUID.class).optional();
    }

    SimulationRunResponse get(UUID id) {
        List<Step> steps = jdbc.sql("""
                SELECT title, detail, source, occurred_at, recorded_at FROM simulation_steps
                WHERE run_id = :id AND title IS NOT NULL ORDER BY occurred_at, sequence
                """).param("id", id)
                .query((row, number) -> new Step(row.getString("title"), row.getString("detail"),
                        row.getString("source"), instant(row, "occurred_at"), instant(row, "recorded_at"))).list();
        return jdbc.sql(SELECT + "WHERE id = :id").param("id", id)
                .query((row, number) -> read(row, steps)).optional().orElseThrow(SimulationException::unknownRun);
    }

    /** Newest first. */
    SimulationRunPage search(int page, int size) {
        long total = jdbc.sql("SELECT count(*) FROM simulation_runs").query(Long.class).single();
        List<SimulationRunSummary> runs = jdbc.sql(SELECT + "ORDER BY created_at DESC, id LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", (long) page * size).query(this::summarize).list();
        return new SimulationRunPage(runs, page, size, total, Math.toIntExact(Math.ceilDiv(total, size)));
    }

    /** The latest finished run of each scenario. */
    Map<String, SimulationRunSummary> findLatestResults() {
        Map<String, SimulationRunSummary> latest = new HashMap<>();
        jdbc.sql("SELECT DISTINCT ON (scenario) * FROM simulation_runs WHERE completed_at IS NOT NULL "
                + "ORDER BY scenario, created_at DESC").query(this::summarize).list()
                .forEach(run -> latest.put(run.scenarioId(), run));
        return latest;
    }

    int countRuns() {
        return limits.used(ACTIVITY);
    }

    private SimulationRunSummary summarize(ResultSet row, int number) throws SQLException {
        String scenario = row.getString("scenario");
        Instant createdAt = instant(row, "created_at");
        Instant completedAt = instant(row, "completed_at");
        return new SimulationRunSummary(row.getObject("id", UUID.class), scenario, title(scenario),
                ExecutionType.valueOf(row.getString("execution_type")),
                SimulationStatus.valueOf(row.getString("status")), createdAt, completedAt,
                SimulationRunResponse.duration(createdAt, completedAt));
    }

    private SimulationRunResponse read(ResultSet row, List<Step> steps) throws SQLException {
        String scenario = row.getString("scenario");
        String evidence = row.getString("evidence");
        String error = row.getString("error_code");
        Instant createdAt = instant(row, "created_at");
        Instant completedAt = instant(row, "completed_at");
        UUID id = row.getObject("id", UUID.class);
        // While a run continues, the code of a failed attempt is of interest for operators only.
        Problem problem = completedAt == null || error == null ? null
                : new Problem(error, SimulationProblem.valueOf(error).message());
        return new SimulationRunResponse(id, scenario, title(scenario),
                ExecutionType.valueOf(row.getString("execution_type")),
                SimulationStatus.valueOf(row.getString("status")), row.getString("waiting_for"), id.toString(),
                createdAt, completedAt, SimulationRunResponse.duration(createdAt, completedAt), problem, steps,
                evidence == null ? SimulationEvidence.nothing() : json.readValue(evidence, SimulationEvidence.class));
    }

    private String title(String scenario) {
        return catalog.find(scenario).map(SimulationDefinition::title).orElse(scenario);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    /** @param repeated whether an earlier request with the same key has started it */
    record StartedRun(SimulationRunResponse run, boolean repeated) {
    }
}
