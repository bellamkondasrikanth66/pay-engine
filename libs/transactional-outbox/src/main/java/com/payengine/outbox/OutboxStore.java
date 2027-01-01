package com.payengine.outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Claims events and records what became of them. Each method is one short statement with its
 * own transaction, so no lock is held while Kafka is called.
 */
class OutboxStore {

    private final JdbcClient jdbc;

    private final Clock clock;

    private final Duration leaseDuration;

    OutboxStore(JdbcClient jdbc, Clock clock, Duration leaseDuration) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.leaseDuration = leaseDuration;
    }

    /**
     * Leases the event that has been due for the longest time. An event is not available while
     * an earlier one of the same aggregate is unpublished, even if that one has failed, so a
     * later event can never overtake it. Looks in all workspaces.
     */
    Optional<OutboxEvent> claimNext() {
        Instant now = clock.instant();
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE outbox_events
                SET lease_owner = :owner, lease_expires_at = :expiresAt, attempt_count = attempt_count + 1
                WHERE id = (
                    SELECT due.id FROM outbox_events due
                    WHERE due.status = 'PENDING'
                      AND COALESCE(due.lease_expires_at, due.next_attempt_at) <= :now
                      AND NOT EXISTS (
                          SELECT FROM outbox_events earlier
                          WHERE earlier.aggregate_type = due.aggregate_type
                            AND earlier.aggregate_id = due.aggregate_id
                            AND earlier.aggregate_sequence < due.aggregate_sequence
                            AND earlier.status <> 'PUBLISHED')
                    ORDER BY COALESCE(due.lease_expires_at, due.next_attempt_at)
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING *
                """)
                .param("owner", UUID.randomUUID())
                .param("expiresAt", utc(now.plus(leaseDuration)))
                .param("now", utc(now))
                .query(OutboxStore::toEvent)
                .optional());
    }

    /** Returns false if another publisher has taken over, in which case nothing changes. */
    boolean markPublished(OutboxEvent event) {
        return update(event, """
                UPDATE outbox_events
                SET status = 'PUBLISHED', published_at = :now, next_attempt_at = NULL, lease_owner = NULL,
                    lease_expires_at = NULL, last_error = NULL
                WHERE id = :id AND lease_owner = :owner AND status = 'PENDING'
                """, statement -> statement.param("now", utc(clock.instant())));
    }

    boolean scheduleRetry(OutboxEvent event, Duration delay, String error) {
        return release(event, "PENDING", utc(clock.instant().plus(delay)), error);
    }

    /** Keeps the event for an operator. It is not tried again, and later ones wait for it. */
    boolean markFailed(OutboxEvent event, String error) {
        return release(event, "FAILED", null, error);
    }

    private boolean release(OutboxEvent event, String status, OffsetDateTime nextAttempt, String error) {
        return update(event, """
                UPDATE outbox_events
                SET status = :status, next_attempt_at = :nextAttempt, lease_owner = NULL, lease_expires_at = NULL,
                    last_error = :error
                WHERE id = :id AND lease_owner = :owner AND status = 'PENDING'
                """, statement -> statement
                .param("status", status)
                .param("nextAttempt", nextAttempt, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("error", error));
    }

    private boolean update(OutboxEvent event, String sql, UnaryOperator<StatementSpec> parameters) {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(event.workspaceId())) {
            return parameters.apply(jdbc.sql(sql).param("id", event.id()).param("owner", event.leaseOwner()))
                    .update() == 1;
        }
    }

    /** @param oldestAge zero if nothing is waiting */
    record Backlog(long pending, long failed, Duration oldestAge) {
    }

    /** Of all workspaces. Only unpublished events are read, and an index contains exactly those. */
    Backlog backlog() {
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                    count(*) FILTER (WHERE status = 'FAILED') AS failed, min(created_at) AS oldest
                FROM outbox_events WHERE status <> 'PUBLISHED'
                """).query((row, number) -> new Backlog(row.getLong("pending"), row.getLong("failed"),
                        ageOf(row.getObject("oldest", OffsetDateTime.class)))).single());
    }

    private Duration ageOf(OffsetDateTime oldest) {
        Duration age = oldest == null ? Duration.ZERO : Duration.between(oldest.toInstant(), clock.instant());
        return age.isPositive() ? age : Duration.ZERO;
    }

    private static OutboxEvent toEvent(ResultSet row, int number) throws SQLException {
        return new OutboxEvent(
                row.getObject("id", UUID.class),
                row.getObject("workspace_id", UUID.class),
                row.getString("aggregate_type"),
                row.getObject("aggregate_id", UUID.class),
                row.getLong("aggregate_sequence"),
                row.getString("event_type"),
                row.getInt("schema_version"),
                row.getString("topic"),
                row.getString("partition_key"),
                row.getString("payload"),
                row.getString("correlation_id"),
                row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                row.getInt("attempt_count"),
                row.getObject("lease_owner", UUID.class),
                row.getString("trace_parent"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
