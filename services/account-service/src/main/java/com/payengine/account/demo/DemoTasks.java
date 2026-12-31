package com.payengine.account.demo;

import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The workers' side of the registry. A worker that stops loses its lease, and another one continues
 * from the last stage. Whatever an outdated attempt reports changes nothing.
 */
@Component
class DemoTasks {

    private static final String PREPARING = "status = 'PROVISIONING'";

    private static final String REMOVING = "status IN ('RETIRED', 'ANNOUNCED')";

    private final JdbcClient jdbc;

    private final DemoProperties demo;

    DemoTasks(JdbcClient jdbc, DemoProperties demo) {
        this.jdbc = jdbc;
        this.demo = demo;
    }

    Optional<DemoTask> claimPreparation() {
        return claim(PREPARING);
    }

    Optional<DemoTask> claimRemoval() {
        return claim(REMOVING);
    }

    /** Also renews the lease. Can be a part of the transaction that does the work of the stage. */
    boolean advance(DemoTask task, DemoStage next) {
        return update(task, PREPARING, "stage = '" + next + "'", null, Instant.now().plus(demo.leaseDuration()));
    }

    boolean ready(DemoTask task) {
        return update(task, PREPARING, "status = 'READY', ready_at = now()", null, null);
    }

    boolean fail(DemoTask task, String error) {
        return update(task, PREPARING, "status = 'FAILED'", error, null);
    }

    boolean prepareAgain(DemoTask task, Duration delay, String error) {
        return update(task, PREPARING, "status = status", error, Instant.now().plus(delay));
    }

    /** All services know that the workspace has ended. Its records can go when they were kept long enough. */
    void announced(DemoTask task) {
        update(task, REMOVING, "status = 'ANNOUNCED'", null, task.retiredAt().plus(demo.retention()));
    }

    void removeAgain(DemoTask task, Duration delay, String error) {
        update(task, REMOVING, "status = status", error, Instant.now().plus(delay));
    }

    void removed(DemoTask task) {
        jdbc.sql("DELETE FROM demo_workspaces WHERE id = :id AND " + REMOVING)
                .param("id", task.workspaceId()).update();
    }

    private Optional<DemoTask> claim(String kind) {
        Instant now = Instant.now();
        return jdbc.sql("""
                UPDATE demo_workspaces SET attempt_count = attempt_count + 1, next_attempt_at = :leaseEnd
                WHERE id = (
                    SELECT id FROM demo_workspaces WHERE %s AND next_attempt_at <= :now
                    ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id, stage, status, created_at, retired_at, attempt_count
                """.formatted(kind))
                .param("leaseEnd", utc(now.plus(demo.leaseDuration())))
                .param("now", utc(now))
                .query((row, number) -> new DemoTask(row.getObject("id", UUID.class),
                        DemoStage.valueOf(row.getString("stage")), row.getString("status").equals("ANNOUNCED"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant(),
                        Optional.ofNullable(row.getObject("retired_at", OffsetDateTime.class))
                                .map(OffsetDateTime::toInstant).orElse(null),
                        row.getInt("attempt_count")))
                .optional();
    }

    /** The kind and the change are constants of this class, never text from outside. */
    private boolean update(DemoTask task, String kind, String change, String error, Instant nextAttempt) {
        return jdbc.sql("UPDATE demo_workspaces SET " + change + ", last_error = :error, "
                + "next_attempt_at = :nextAttempt WHERE id = :id AND attempt_count = :attempt AND " + kind)
                .param("error", error, Types.VARCHAR)
                .param("nextAttempt", nextAttempt == null ? null : utc(nextAttempt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", task.workspaceId())
                .param("attempt", task.attempt())
                .update() == 1;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
