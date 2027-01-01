package com.payengine.reconciliation.summary;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;

import com.payengine.observability.SampledGauges;
import com.payengine.reconciliation.finding.FindingCategory;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What is open at the moment, in all workspaces together. Findings are what earlier verifications
 * have shown, so none of these numbers proves that a balance is right.
 */
@Component
class StateMetrics {

    private final JdbcClient jdbc;

    StateMetrics(SampledGauges gauges, JdbcClient jdbc) {
        this.jdbc = jdbc;
        SampledGauges.Source<State> state = gauges.from(() -> WorkspaceContext.acrossAll(this::read));
        for (FindingCategory category : FindingCategory.values()) {
            if (category != FindingCategory.RESOLVED) {
                state.gauge("payengine.reconciliation.findings", "Findings that were not resolved", null,
                        Tags.of("category", category.name()), now -> now.findings().get(category));
            }
        }
        state.gauge("payengine.reconciliation.findings.severe",
                        "Financial discrepancies with a high or critical severity", State::severe)
                .gauge("payengine.reconciliation.cases.open", "Cases that are neither resolved nor acknowledged",
                        State::openCases)
                .gauge("payengine.reconciliation.queue.pending", "Records that wait for their verification",
                        State::pending)
                .gauge("payengine.reconciliation.queue.overdue", "How long the oldest of them has been due",
                        "seconds", Tags.empty(), now -> now.overdue().toMillis() / 1000.0)
                .gauge("payengine.reconciliation.last.success", "When a run last examined everything in its scope",
                        "seconds", Tags.empty(), now -> now.lastSuccess() == null ? null
                                : now.lastSuccess().toEpochMilli() / 1000.0);
    }

    /** Each part uses an index or a table that stays small. Records themselves are not counted. */
    private State read() {
        return jdbc.sql("""
                WITH finding_counts AS (
                    SELECT count(*) FILTER (WHERE category = 'FINANCIAL_DISCREPANCY') AS financial,
                        count(*) FILTER (WHERE category = 'FINANCIAL_DISCREPANCY'
                            AND severity IN ('HIGH', 'CRITICAL')) AS severe,
                        count(*) FILTER (WHERE category = 'INCONCLUSIVE') AS inconclusive,
                        count(*) FILTER (WHERE category = 'HISTORICAL_EXCEPTION') AS historical,
                        count(*) FILTER (WHERE category = 'VERIFIED_TEST_ARTIFACT') AS test_artifacts
                    FROM reconciliation_findings
                    WHERE category <> 'RESOLVED'
                )
                SELECT *,
                    (SELECT count(*) FROM investigation_cases WHERE closed_at IS NULL) AS open_cases,
                    (SELECT count(*) FROM verification_queue) AS pending,
                    (SELECT min(due_at) FROM verification_queue) AS due,
                    (SELECT max(finished_at) FROM reconciliation_runs WHERE status = 'COMPLETED') AS successful
                FROM finding_counts
                """).query(StateMetrics::toState).single();
    }

    private static State toState(ResultSet row, int number) throws SQLException {
        Instant due = instant(row, "due");
        Duration overdue = due == null ? Duration.ZERO : Duration.between(due, Instant.now());
        return new State(Map.of(
                FindingCategory.FINANCIAL_DISCREPANCY, row.getLong("financial"),
                FindingCategory.INCONCLUSIVE, row.getLong("inconclusive"),
                FindingCategory.HISTORICAL_EXCEPTION, row.getLong("historical"),
                FindingCategory.VERIFIED_TEST_ARTIFACT, row.getLong("test_artifacts")),
                row.getLong("severe"), row.getLong("open_cases"), row.getLong("pending"),
                overdue.isNegative() ? Duration.ZERO : overdue, instant(row, "successful"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private record State(Map<FindingCategory, Long> findings, long severe, long openCases, long pending,
            Duration overdue, Instant lastSuccess) {
    }
}
