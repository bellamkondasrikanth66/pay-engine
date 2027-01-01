package com.payengine.account.demo;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.workspace.Workspaces;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The visitors' side of the registry: creates, extends, replaces and ends workspaces. The records
 * within them are created and removed later, by workers.
 */
@Service
class DemoWorkspaces {

    private static final Logger log = LoggerFactory.getLogger(DemoWorkspaces.class);

    /** Any constant that nothing else in this database uses. */
    private static final long CAPACITY_LOCK = 7_291_001;

    /** Uses the parameter :now, because a workspace ends on time even if the worker is late. */
    private static final String SELECT = """
            SELECT id, generation, stage, created_at, expires_at, ends_at,
                CASE WHEN retired_at IS NOT NULL OR expires_at <= :now THEN 'ENDED' ELSE status END AS status
            FROM demo_workspaces WHERE\s""";

    private final JdbcClient jdbc;

    private final Workspaces workspaces;

    private final DemoProperties demo;

    private final DemoMetrics metrics;

    DemoWorkspaces(JdbcClient jdbc, Workspaces workspaces, DemoProperties demo, DemoMetrics metrics) {
        this.jdbc = jdbc;
        this.workspaces = workspaces;
        this.demo = demo;
        this.metrics = metrics;
    }

    /** @throws DemoWorkspaceException if the launch is too old to be a repetition, or its workspace has ended */
    @Transactional(readOnly = true)
    Optional<DemoWorkspace> findLaunch(String key) {
        Instant now = now();
        Optional<DemoWorkspace> launched = jdbc.sql(SELECT + "launch_key = :key")
                .param("now", utc(now)).param("key", key).query(DemoWorkspaces::read).optional();
        launched.ifPresent(workspace -> {
            boolean recent = workspace.createdAt().plus(demo.launchReplay()).isAfter(now);
            if (workspace.status() == DemoStatus.ENDED || !recent) {
                throw DemoWorkspaceException.launchOutdated();
            }
        });
        return launched;
    }

    /** The same key returns the same workspace, however many requests arrive at once. */
    @Transactional
    DemoWorkspace launch(String key) {
        oneAtATime();
        return findLaunch(key).orElseGet(() -> {
            Instant now = now();
            return create(key, null, 1, now.plus(demo.lifetime()), now);
        });
    }

    @Transactional(readOnly = true)
    DemoWorkspace get(UUID id) {
        return find(id, now());
    }

    /** The visitor is still there. Nothing extends a workspace that has ended, or beyond its lifetime. */
    @Transactional
    DemoWorkspace extend(UUID id) {
        Instant now = now();
        int extended = jdbc.sql("""
                UPDATE demo_workspaces SET expires_at = LEAST(ends_at, GREATEST(expires_at, :expiresAt))
                WHERE id = :id AND retired_at IS NULL AND expires_at > :now
                """).param("expiresAt", utc(now.plus(demo.idleTimeout()))).param("id", id).param("now", utc(now))
                .update();
        DemoWorkspace workspace = find(id, now);
        if (extended == 0) {
            throw DemoWorkspaceException.ended();
        }
        return workspace;
    }

    /**
     * Ends a workspace and creates the next one for the same visitor. Repeating it returns that
     * next one. A reset does not prolong the visit beyond its original end.
     */
    @Transactional
    DemoWorkspace replace(UUID id) {
        oneAtATime();
        Instant now = now();
        Optional<DemoWorkspace> next = jdbc.sql(SELECT + "replaces = :id")
                .param("now", utc(now)).param("id", id).query(DemoWorkspaces::read).optional();
        if (next.isPresent()) {
            return next.get();
        }
        DemoWorkspace old = find(id, now);
        if (old.status() == DemoStatus.ENDED) {
            throw DemoWorkspaceException.ended();
        }
        end(id, now, DemoMetrics.End.RESET);
        return create(null, id, old.generation() + 1, old.endsAt(), now);
    }

    /** The visitor has left. Does nothing if the workspace has ended already. */
    @Transactional
    void retire(UUID id) {
        end(id, now(), DemoMetrics.End.EXIT);
    }

    /** Several instances may do this at once. */
    @Transactional
    void retireExpired() {
        Instant now = now();
        List<UUID> expired = jdbc.sql("""
                SELECT id FROM demo_workspaces WHERE retired_at IS NULL AND expires_at <= :now
                FOR UPDATE SKIP LOCKED
                """).param("now", utc(now)).query(UUID.class).list();
        expired.forEach(id -> end(id, now, DemoMetrics.End.EXPIRED));
    }

    private void end(UUID id, Instant now, DemoMetrics.End reason) {
        int ended = jdbc.sql("""
                UPDATE demo_workspaces SET status = 'RETIRED', retired_at = :now, next_attempt_at = :now
                WHERE id = :id AND retired_at IS NULL
                """).param("now", utc(now)).param("id", id).update();
        if (ended == 1) {
            // This service stops accepting the visitor's requests at once, and the others soon.
            workspaces.retire(id);
            metrics.ended(reason);
            log.atInfo().addKeyValue("workspaceId", id).log("Demo workspace ended");
        }
    }

    private DemoWorkspace create(String launchKey, UUID replaces, int generation, Instant endsAt, Instant now) {
        boolean free = jdbc.sql("""
                SELECT count(*) < :maxStored
                    AND count(*) FILTER (WHERE status IN ('PROVISIONING', 'READY') AND expires_at > :now) < :maxActive
                FROM demo_workspaces
                """).param("maxStored", demo.maxStored()).param("maxActive", demo.maxActive())
                .param("now", utc(now)).query(Boolean.class).single();
        if (!free) {
            metrics.refused();
            log.warn("A demo workspace was refused, because the limit is reached");
            throw DemoWorkspaceException.capacityReached();
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO demo_workspaces (id, launch_key, replaces, generation, status, stage, created_at,
                    expires_at, ends_at, next_attempt_at)
                VALUES (:id, :launchKey, :replaces, :generation, 'PROVISIONING', 'REGISTRATION', :now,
                    LEAST(:endsAt, :expiresAt), :endsAt, :now)
                """)
                .param("id", id)
                .param("launchKey", launchKey)
                .param("replaces", replaces)
                .param("generation", generation)
                .param("now", utc(now))
                .param("expiresAt", utc(now.plus(demo.idleTimeout())))
                .param("endsAt", utc(endsAt))
                .update();
        metrics.requested(replaces != null);
        log.atInfo().addKeyValue("workspaceId", id).addKeyValue("generation", generation)
                .log("Demo workspace requested");
        return find(id, now);
    }

    private DemoWorkspace find(UUID id, Instant now) {
        return jdbc.sql(SELECT + "id = :id").param("now", utc(now)).param("id", id)
                .query(DemoWorkspaces::read).optional().orElseThrow(DemoWorkspaceException::notFound);
    }

    /** Otherwise two launches could both see the last free place. It ends with the transaction. */
    private void oneAtATime() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:lock)").param("lock", CAPACITY_LOCK).query((row, number) -> 1).single();
    }

    private static DemoWorkspace read(ResultSet row, int number) throws SQLException {
        return new DemoWorkspace(row.getObject("id", UUID.class), row.getInt("generation"),
                DemoStatus.valueOf(row.getString("status")), DemoStage.valueOf(row.getString("stage")),
                instant(row, "created_at"), instant(row, "expires_at"), instant(row, "ends_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
