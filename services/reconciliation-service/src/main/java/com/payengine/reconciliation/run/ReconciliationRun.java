package com.payengine.reconciliation.run;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

/** A run as it is stored. */
record ReconciliationRun(
        UUID id,
        UUID workspaceId,
        RunType type,
        RunTrigger trigger,
        String requestedBy,
        RunStatus status,
        RunResult result,
        Instant scanFrom,
        Instant cutoff,
        RunPhase phase,
        String cursor,
        int paymentsScanned,
        int transactionsScanned,
        int paymentsExamined,
        int transactionsExamined,
        int matched,
        int expected,
        int pending,
        int inconclusive,
        int discrepancies,
        int findingsRechecked,
        Integer notExamined,
        Integer openFindings,
        Integer acknowledgedFindings,
        UUID leaseOwner,
        int failedAttempts,
        String errorCode,
        String errorDetail,
        String correlationId,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {

    static ReconciliationRun from(ResultSet row, int number) throws SQLException {
        String result = row.getString("result");
        return new ReconciliationRun(
                row.getObject("id", UUID.class),
                row.getObject("workspace_id", UUID.class),
                RunType.valueOf(row.getString("run_type")),
                RunTrigger.valueOf(row.getString("triggered_by")),
                row.getString("requested_by"),
                RunStatus.valueOf(row.getString("status")),
                result == null ? null : RunResult.valueOf(result),
                instant(row, "scan_from"),
                instant(row, "cutoff"),
                RunPhase.valueOf(row.getString("phase")),
                row.getString("phase_cursor"),
                row.getInt("payments_scanned"),
                row.getInt("transactions_scanned"),
                row.getInt("payments_examined"),
                row.getInt("transactions_examined"),
                row.getInt("matched"),
                row.getInt("expected"),
                row.getInt("pending"),
                row.getInt("inconclusive"),
                row.getInt("discrepancies"),
                row.getInt("findings_rechecked"),
                row.getObject("not_examined", Integer.class),
                row.getObject("open_findings", Integer.class),
                row.getObject("acknowledged_findings", Integer.class),
                row.getObject("lease_owner", UUID.class),
                row.getInt("failed_attempts"),
                row.getString("error_code"),
                row.getString("error_detail"),
                row.getString("correlation_id"),
                instant(row, "created_at"),
                instant(row, "started_at"),
                instant(row, "finished_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
