package com.payengine.reconciliation.run;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.verification.Outcome;
import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores runs and their progress. Every change by a worker requires its lease, so a worker
 * that was too slow cannot disturb the one that replaced it.
 */
@Repository
class RunStore {

    /**
     * The records that belong to a run. A full run also includes known records that the
     * services did not return, which is something to look into.
     */
    private static final String IN_SCOPE = """
            (scanned_by_run = :run OR :full AND %s < :cutoff AND scanned_by_run IS DISTINCT FROM :run)
            """;

    private static final String PAYMENTS_IN_SCOPE = "FROM payment_snapshots WHERE "
            + IN_SCOPE.formatted("COALESCE(source_created_at, source_updated_at)");

    private static final String TRANSACTIONS_IN_SCOPE = "FROM ledger_snapshots WHERE "
            + IN_SCOPE.formatted("posted_at");

    private static final String IF_LEASED = "WHERE id = :run AND status = 'RUNNING' AND lease_owner = :owner";

    private final JdbcClient jdbc;

    private final Projections projections;

    private final RunProperties properties;

    private final Clock clock;

    RunStore(JdbcClient jdbc, Projections projections, RunProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.projections = projections;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Requests a run unless another one is active in this workspace.
     *
     * @param operator null for the schedule
     * @param unlessSince does nothing if there is already such a run since this time; null for
     * no such condition. A full run counts as an incremental one too
     */
    @Transactional
    public Optional<UUID> create(RunType type, String operator, Instant unlessSince) {
        return jdbc.sql("""
                INSERT INTO reconciliation_runs (id, run_type, triggered_by, requested_by, status, scan_from, cutoff,
                    phase, correlation_id, created_at)
                SELECT gen_random_uuid(), :type, :trigger, CAST(:operator AS varchar), 'REQUESTED',
                    CASE WHEN :type = 'INCREMENTAL' THEN (
                        SELECT max(cutoff) - make_interval(secs => :overlap) FROM reconciliation_runs
                        WHERE status = 'COMPLETED') END,
                    :now, 'PAYMENT_SCAN', :correlationId, :now
                WHERE CAST(:unlessSince AS timestamptz) IS NULL OR NOT EXISTS (
                    SELECT FROM reconciliation_runs
                    WHERE created_at > :unlessSince AND (run_type = :type OR run_type = 'FULL'))
                ON CONFLICT (workspace_id) WHERE status IN ('REQUESTED', 'RUNNING', 'INTERRUPTED') DO NOTHING
                RETURNING id
                """)
                .param("type", type.name())
                .param("trigger", (operator == null ? RunTrigger.SCHEDULE : RunTrigger.OPERATOR).name())
                .param("operator", operator)
                .param("overlap", (double) properties.overlap().toSeconds())
                .param("now", utc(now()))
                .param("correlationId", CorrelationId.current())
                .param("unlessSince", utc(unlessSince), Types.TIMESTAMP_WITH_TIMEZONE)
                .query(UUID.class).optional();
    }

    /**
     * Takes an active run of any workspace that nobody works on. A lease that expired counts as a
     * failed attempt, so a run that makes its worker crash does not go on forever.
     */
    public Optional<ReconciliationRun> claim() {
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE reconciliation_runs
                SET failed_attempts = failed_attempts + CASE status WHEN 'RUNNING' THEN 1 ELSE 0 END,
                    status = 'RUNNING', lease_owner = gen_random_uuid(), lease_until = :until,
                    next_attempt_at = NULL, started_at = COALESCE(started_at, :now)
                WHERE id = (
                    SELECT id FROM reconciliation_runs
                    WHERE status = 'REQUESTED'
                       OR status = 'INTERRUPTED' AND next_attempt_at <= :now
                       OR status = 'RUNNING' AND lease_until <= :now
                    ORDER BY COALESCE(lease_until, next_attempt_at, created_at)
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING *
                """)
                .param("now", utc(now()))
                .param("until", utc(now().plus(properties.leaseDuration())))
                .query(ReconciliationRun::from).optional());
    }

    /** @throws LeaseLostException if another worker has taken over */
    public void renewLease(ReconciliationRun run) {
        changeOne(jdbc.sql("UPDATE reconciliation_runs SET lease_until = :until " + IF_LEASED)
                .param("until", utc(now().plus(properties.leaseDuration()))), run);
    }

    /** Stores one page of payments together with the progress. */
    @Transactional
    public ReconciliationRun savePayments(ReconciliationRun run, List<PaymentSnapshot> page, String nextCursor) {
        ReconciliationRun progress = advance(run, nextCursor, "payments_scanned", page.size());
        page.forEach(projections::save);
        projections.markPaymentsScanned(run.id(), page.stream().map(PaymentSnapshot::id).toList());
        return progress;
    }

    /** Stores one page of ledger transactions together with the progress. */
    @Transactional
    public ReconciliationRun saveTransactions(ReconciliationRun run, List<LedgerSnapshot> page, String nextCursor) {
        ReconciliationRun progress = advance(run, nextCursor, "transactions_scanned", page.size());
        page.forEach(projections::save);
        projections.markTransactionsScanned(run.id(), page.stream().map(LedgerSnapshot::id).toList());
        return progress;
    }

    /** Continues with the next page, or with the next phase if there is none. */
    ReconciliationRun advance(ReconciliationRun run, String nextCursor, String counter, int count) {
        return advance(run, nextCursor, Map.of(counter, count));
    }

    /** @param counts the columns to increase. Never contains anything but names from this package */
    ReconciliationRun advance(ReconciliationRun run, String nextCursor, Map<String, Integer> counts) {
        StringBuilder increments = new StringBuilder();
        counts.forEach((column, count) -> increments.append(", ").append(column).append(" = ").append(column)
                .append(" + ").append(count));
        return change(jdbc.sql("""
                UPDATE reconciliation_runs
                SET phase = :phase, phase_cursor = :cursor, lease_until = :until, failed_attempts = 0,
                    error_code = NULL, error_detail = NULL""" + increments + " " + IF_LEASED + " RETURNING *")
                .param("phase", (nextCursor == null ? run.phase().next() : run.phase()).name())
                .param("cursor", nextCursor)
                .param("until", utc(now().plus(properties.leaseDuration()))), run);
    }

    ReconciliationRun countOutcomes(ReconciliationRun run, String nextCursor, List<Outcome> outcomes) {
        Map<String, Integer> counts = new HashMap<>();
        if (!outcomes.isEmpty()) {
            counts.put(run.phase() == RunPhase.PAYMENT_CHECK ? "payments_examined" : "transactions_examined",
                    outcomes.size());
        }
        outcomes.forEach(outcome -> counts.merge(switch (outcome) {
            case MATCHED -> "matched";
            case EXPECTED -> "expected";
            case PENDING -> "pending";
            case INCONCLUSIVE -> "inconclusive";
            case DISCREPANCY -> "discrepancies";
        }, 1, Integer::sum));
        return advance(run, nextCursor, counts);
    }

    /** @param returned false if a full run expected the record and its service did not return it */
    record ScannedRecord(UUID id, boolean returned) {
    }

    /** The next records to judge, in the order of their IDs. */
    List<ScannedRecord> nextRecords(ReconciliationRun run) {
        boolean payments = run.phase() == RunPhase.PAYMENT_CHECK;
        String id = payments ? "payment_id" : "transaction_id";
        return inScope("SELECT " + id + " AS id, scanned_by_run IS NOT DISTINCT FROM :run AS returned "
                + (payments ? PAYMENTS_IN_SCOPE : TRANSACTIONS_IN_SCOPE)
                + " AND (CAST(:cursor AS uuid) IS NULL OR " + id + " > CAST(:cursor AS uuid)) ORDER BY " + id
                + " LIMIT :size", run)
                .param("cursor", run.cursor())
                .param("size", properties.pageSize())
                .query((row, number) -> new ScannedRecord(row.getObject("id", UUID.class),
                        row.getBoolean("returned"))).list();
    }

    /** An open finding whose subject this run has not verified. */
    record OpenFinding(UUID id, Subject subject) {
    }

    List<OpenFinding> nextOpenFindings(ReconciliationRun run) {
        return jdbc.sql("""
                SELECT id, subject_type, subject_id FROM reconciliation_findings
                WHERE status <> 'RESOLVED' AND subject_type <> 'LEDGER' AND last_verified_at < :startedAt
                  AND (CAST(:cursor AS uuid) IS NULL OR id > CAST(:cursor AS uuid))
                ORDER BY id LIMIT :size
                """)
                .param("startedAt", utc(run.startedAt()))
                .param("cursor", run.cursor())
                .param("size", properties.pageSize())
                .query((row, number) -> new OpenFinding(row.getObject("id", UUID.class), new Subject(
                        Subject.Type.valueOf(row.getString("subject_type")), row.getObject("subject_id", UUID.class))))
                .list();
    }

    /** Leaves the run to a later attempt. */
    void interrupt(ReconciliationRun run, String errorCode, String detail) {
        change(jdbc.sql("""
                UPDATE reconciliation_runs
                SET status = 'INTERRUPTED', lease_owner = NULL, lease_until = NULL,
                    failed_attempts = failed_attempts + 1, next_attempt_at = :next, error_code = :code,
                    error_detail = :detail
                """ + IF_LEASED + " RETURNING *")
                .param("next", utc(now().plus(properties.retryDelay())))
                .param("code", errorCode)
                .param("detail", detail), run);
    }

    /** Ends a run that examined everything. */
    @Transactional
    public ReconciliationRun complete(ReconciliationRun run) {
        return finish(run, RunStatus.COMPLETED, null, null);
    }

    /** Ends a run that could not examine everything. */
    @Transactional
    public ReconciliationRun giveUp(ReconciliationRun run, RunStatus status, String errorCode, String detail) {
        return finish(run, status, errorCode, detail);
    }

    private ReconciliationRun finish(ReconciliationRun run, RunStatus status, String errorCode, String detail) {
        int inScope = count("SELECT count(*) " + PAYMENTS_IN_SCOPE, run)
                + count("SELECT count(*) " + TRANSACTIONS_IN_SCOPE, run);
        int examined = run.paymentsExamined() + run.transactionsExamined();
        int open = countFindings("CONFIRMED");
        int acknowledged = countFindings("ACKNOWLEDGED");
        RunResult result = status != RunStatus.COMPLETED ? RunResult.INCOMPLETE
                : open > 0 ? RunResult.DISCREPANCIES
                : run.pending() > 0 ? RunResult.UNDECIDED_RECORDS
                : acknowledged > 0 ? RunResult.ACKNOWLEDGED_EXCEPTIONS
                // A finding of this run was resolved before its end. The next run can tell more.
                : run.discrepancies() + run.inconclusive() > 0 ? RunResult.UNDECIDED_RECORDS : RunResult.CLEAN;
        return change(jdbc.sql("""
                UPDATE reconciliation_runs
                SET status = :status, result = :result, lease_owner = NULL, lease_until = NULL, finished_at = :now,
                    not_examined = :notExamined, open_findings = :open, acknowledged_findings = :acknowledged,
                    error_code = :code, error_detail = :detail
                """ + IF_LEASED + " RETURNING *")
                .param("status", status.name())
                .param("result", result.name())
                .param("now", utc(now()))
                // New records can become known during a run, and belong to the next one.
                .param("notExamined", status == RunStatus.COMPLETED ? 0 : Math.max(0, inScope - examined))
                .param("open", open)
                .param("acknowledged", acknowledged)
                .param("code", errorCode)
                .param("detail", detail), run);
    }

    Optional<ReconciliationRun> find(UUID id) {
        return jdbc.sql("SELECT * FROM reconciliation_runs WHERE id = :id").param("id", id)
                .query(ReconciliationRun::from).optional();
    }

    List<ReconciliationRun> search(RunSearchRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        String condition = condition(request, parameters);
        parameters.put("size", request.size());
        parameters.put("offset", (long) request.page() * request.size());
        return jdbc.sql("SELECT * FROM reconciliation_runs WHERE " + condition + " ORDER BY created_at "
                + (request.sort().endsWith(",desc") ? "DESC" : "ASC") + ", id LIMIT :size OFFSET :offset")
                .params(parameters).query(ReconciliationRun::from).list();
    }

    long count(RunSearchRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        return jdbc.sql("SELECT count(*) FROM reconciliation_runs WHERE " + condition(request, parameters))
                .params(parameters).query(Long.class).single();
    }

    /** Built from fixed texts. Every value from the request is a parameter. */
    private static String condition(RunSearchRequest request, Map<String, Object> parameters) {
        List<String> conditions = new ArrayList<>(List.of("TRUE"));
        add("run_type = :type", "type", request.type(), conditions, parameters);
        add("status = :status", "status", request.status(), conditions, parameters);
        add("result = :result", "result", request.result(), conditions, parameters);
        add("created_at >= :from", "from", utc(request.from()), conditions, parameters);
        add("created_at < :to", "to", utc(request.to()), conditions, parameters);
        return String.join(" AND ", conditions);
    }

    private static void add(String condition, String name, Object value, List<String> conditions,
            Map<String, Object> parameters) {
        if (value != null) {
            conditions.add(condition);
            parameters.put(name, value instanceof Enum<?> constant ? constant.name() : value);
        }
    }

    private ReconciliationRun change(StatementSpec update, ReconciliationRun run) {
        return update.param("run", run.id()).param("owner", run.leaseOwner())
                .query(ReconciliationRun::from).optional().orElseThrow(LeaseLostException::new);
    }

    private static void changeOne(StatementSpec update, ReconciliationRun run) {
        if (update.param("run", run.id()).param("owner", run.leaseOwner()).update() == 0) {
            throw new LeaseLostException();
        }
    }

    private StatementSpec inScope(String query, ReconciliationRun run) {
        return jdbc.sql(query).param("run", run.id()).param("full", run.type() == RunType.FULL)
                .param("cutoff", utc(run.cutoff()));
    }

    private int count(String query, ReconciliationRun run) {
        return inScope(query, run).query(Integer.class).single();
    }

    private int countFindings(String status) {
        return jdbc.sql("SELECT count(*) FROM reconciliation_findings WHERE status = :status")
                .param("status", status).query(Integer.class).single();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
