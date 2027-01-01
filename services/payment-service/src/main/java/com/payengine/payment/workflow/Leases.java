package com.payengine.payment.workflow;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Grants leases on unfinished work, across all instances of this service. */
@Component
public class Leases {

    private final JdbcClient jdbc;

    private final Clock clock;

    private final RecoveryProperties recovery;

    public Leases(JdbcClient jdbc, Clock clock, RecoveryProperties recovery) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.recovery = recovery;
    }

    /** For work that is created already leased, so that no recovery worker takes it. */
    public Lease newLease() {
        return new Lease(UUID.randomUUID(),
                clock.instant().truncatedTo(ChronoUnit.MICROS).plus(recovery.leaseDuration()));
    }

    /**
     * Leases the work that has been due for the longest time, whether it was scheduled or
     * its previous lease expired. The row is locked only for this statement, and rows that
     * another instance is claiming at the same moment are skipped. Looks in all workspaces.
     */
    public Optional<ClaimedWork> claimNext(WorkType type) {
        Lease lease = newLease();
        Instant now = clock.instant();
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE %1$s
                SET lease_owner = :owner, lease_expires_at = :expiresAt, retry_count = retry_count + 1,
                    version = version + 1
                WHERE id = (
                    SELECT id FROM %1$s
                    WHERE COALESCE(lease_expires_at, next_retry_at) <= :now
                    ORDER BY COALESCE(lease_expires_at, next_retry_at)
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING id, workspace_id, correlation_id, trace_parent
                """.formatted(type.table()))
                .param("owner", lease.owner())
                .param("expiresAt", lease.expiresAt().atOffset(ZoneOffset.UTC))
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query((row, number) -> new ClaimedWork(row.getObject("id", UUID.class),
                        row.getObject("workspace_id", UUID.class), row.getString("correlation_id"),
                        row.getString("trace_parent"), lease))
                .optional());
    }

    public enum WorkType {
        PAYMENT("payments"),
        REFUND("refunds");

        private final String table;

        WorkType(String table) {
            this.table = table;
        }

        private String table() {
            return table;
        }
    }

    /** @param cause the span that requested the work, or null if it was not recorded */
    public record ClaimedWork(UUID id, UUID workspaceId, String correlationId, String cause, Lease lease) {
    }
}
