package com.payengine.workspace;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext.Scope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The workspaces that this service knows. Every record belongs to one of them, which a foreign key
 * enforces, so nothing can be stored for an unknown one. An ID is never used a second time.
 */
public class Workspaces {

    private final JdbcClient jdbc;

    private final TransactionTemplate transaction;

    private final List<WorkspaceInitializer> initializers;

    private final Clock clock;

    Workspaces(JdbcClient jdbc, PlatformTransactionManager transactionManager, List<WorkspaceInitializer> initializers,
            Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.initializers = initializers;
        this.clock = clock;
    }

    /**
     * Prepares this service for a new demo workspace. Repeating it changes nothing.
     *
     * @return false if the workspace was removed before, so that it cannot be used again
     */
    public boolean register(UUID id) {
        try (Scope scope = WorkspaceContext.use(id)) {
            return Boolean.TRUE.equals(transaction.execute(status -> {
                // A concurrent registration of the same workspace waits here for the first one.
                boolean created = jdbc.sql("""
                        INSERT INTO workspaces (id, kind, created_at)
                        SELECT :id, 'DEMO', :now
                        WHERE NOT EXISTS (SELECT FROM purged_workspaces WHERE id = :id)
                        ON CONFLICT DO NOTHING
                        """).param("id", id).param("now", now()).update() == 1;
                if (created) {
                    initializers.forEach(WorkspaceInitializer::initialize);
                }
                return created || find(id) != State.PURGED;
            }));
        }
    }

    /**
     * Ends the visitor's use of a workspace. Work that has begun continues to its end, and all
     * records stay. This cannot be undone.
     */
    public void retire(UUID id) {
        jdbc.sql("UPDATE workspaces SET retired_at = :now WHERE id = :id AND kind = 'DEMO' AND retired_at IS NULL")
                .param("id", id).param("now", now()).update();
    }

    /**
     * Removes a retired demo workspace with all of its records. The database function that does
     * this belongs to the owner of the tables, and refuses anything else.
     *
     * @return false if the workspace still has unfinished work or is not retired
     */
    public boolean purge(UUID id) {
        return jdbc.sql("SELECT purge_workspace(:id)").param("id", id).query(Boolean.class).single();
    }

    public State find(UUID id) {
        return jdbc.sql("""
                SELECT CASE WHEN retired_at IS NULL THEN 'ACTIVE' ELSE 'RETIRED' END FROM workspaces WHERE id = :id
                UNION ALL SELECT 'PURGED' FROM purged_workspaces WHERE id = :id
                """).param("id", id).query(String.class).optional().map(State::valueOf).orElse(State.UNKNOWN);
    }

    /** Including the one for development, and without those that are younger. */
    public List<UUID> findActive(Duration minimumAge) {
        return jdbc.sql("SELECT id FROM workspaces WHERE retired_at IS NULL AND created_at <= :latest "
                + "ORDER BY created_at, id")
                .param("latest", now().minus(minimumAge)).query(UUID.class).list();
    }

    private OffsetDateTime now() {
        return Instant.now(clock).atOffset(ZoneOffset.UTC);
    }

    public enum State {
        ACTIVE, RETIRED,
        /** All records are gone. Late events can be ignored. */
        PURGED,
        UNKNOWN
    }
}
