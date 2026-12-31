package com.payengine.payment;

import java.util.UUID;

import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees about workspaces, whatever the application does. */
@IntegrationTest
class WorkspaceSeparationIT {

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private JdbcClient jdbc;

    private final UUID workspace = UUID.randomUUID();

    private final UUID other = UUID.randomUUID();

    private JdbcTemplate service;

    @BeforeEach
    void register() {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            assertThat(workspaces.register(workspace)).isTrue();
            assertThat(workspaces.register(workspace)).as("repeated").isTrue();
        }
        workspaces.register(other);
        service = connect(WorkspaceContext.DEVELOPMENT);
    }

    /** A table that somebody adds without separating it would show every visitor everything. */
    @Test
    void everyTableIsSeparated() {
        assertThat(service.queryForList("""
                SELECT class.relname FROM pg_class class
                WHERE class.relkind IN ('r', 'p') AND class.relnamespace = 'public'::regnamespace
                  AND NOT (class.relrowsecurity AND class.relforcerowsecurity
                      AND 3 = (SELECT count(*) FROM pg_policy WHERE polrelid = class.oid)
                      AND EXISTS (SELECT FROM pg_attribute WHERE attrelid = class.oid AND attname = 'workspace_id'
                          AND attnotnull))
                """, String.class)).containsExactlyInAnyOrder("flyway_schema_history", "workspaces",
                "purged_workspaces");
    }

    @Test
    void recordsAreInvisibleFromEverywhereElse() {
        UUID record = store();

        assertThat(count(connect(workspace), record)).isEqualTo(1);
        assertThat(count(connect(other), record)).isZero();
        assertThat(count(connect(WorkspaceContext.DEVELOPMENT), record)).isZero();
        assertThat(count(connect(null), record)).as("a connection without a workspace").isZero();
        assertThat(connect(other).update("UPDATE outbox_events SET status = status WHERE id = ?", record)).isZero();
    }

    @Test
    void nothingIsStoredWithoutAKnownWorkspace() {
        assertThatThrownBy(() -> store(connect(null), UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox_events");
        assertThatThrownBy(() -> store(connect(UUID.randomUUID()), UUID.randomUUID()))
                .hasMessageContaining("fk_outbox_events_workspace");
    }

    @Test
    void onlyRetiredDemoWorkspacesCanBeRemoved() {
        UUID record = store();

        assertThat(workspaces.purge(workspace)).as("still in use").isFalse();
        assertThat(workspaces.purge(WorkspaceContext.DEVELOPMENT)).isFalse();
        workspaces.retire(WorkspaceContext.DEVELOPMENT);
        assertThat(workspaces.find(WorkspaceContext.DEVELOPMENT)).isEqualTo(State.ACTIVE);
        workspaces.retire(workspace);
        assertThat(count(connect(workspace), record)).as("retiring keeps the records").isEqualTo(1);
        UUID untouched = store(connect(other), UUID.randomUUID());

        assertThat(workspaces.purge(workspace)).isTrue();

        assertThat(count(connect(workspace), record)).isZero();
        assertThat(count(connect(other), untouched)).isEqualTo(1);
        assertThat(workspaces.find(workspace)).isEqualTo(State.PURGED);
        assertThat(workspaces.purge(workspace)).as("repeated").isTrue();
        assertThat(workspaces.register(workspace)).as("used again").isFalse();
        assertThatThrownBy(() -> store(connect(workspace), UUID.randomUUID()))
                .hasMessageContaining("fk_outbox_events_workspace");
    }

    /** Not even the owner of the tables can remove single records, whether or not a workspace is retired. */
    @Test
    void recordsOfARetiredWorkspaceStayImmutable() {
        workspaces.retire(workspace);

        assertThatThrownBy(() -> connect(workspace).update("DELETE FROM payment_attempts"))
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwnerIn(workspace).update("DELETE FROM payment_attempts"))
                .hasMessageContaining("immutable");
    }

    @Test
    void unpublishedEventsKeepAWorkspaceFromBeingRemoved() {
        UUID event = store();
        connect(workspace).update("UPDATE outbox_events SET status = 'PENDING', next_attempt_at = now(), "
                + "published_at = NULL WHERE id = ?", event);
        workspaces.retire(workspace);

        assertThat(workspaces.purge(workspace)).isFalse();
        connect(workspace).update("UPDATE outbox_events SET status = 'PUBLISHED', next_attempt_at = NULL, "
                + "published_at = now() WHERE id = ?", event);
        assertThat(workspaces.purge(workspace)).isTrue();
    }

    /** The same few pooled connections serve everyone in turn. */
    @Test
    void pooledConnectionsNeverKeepAWorkspace() throws Exception {
        store();
        store(connect(other), UUID.randomUUID());
        store(connect(other), UUID.randomUUID());

        Concurrently.run(24, i -> {
            for (int round = 0; round < 20; round++) {
                try (WorkspaceContext.Scope scope = WorkspaceContext.use(i % 2 == 0 ? workspace : other)) {
                    assertThat(countEvents()).isEqualTo(i % 2 == 0 ? 1 : 2);
                }
                try (WorkspaceContext.Scope scope = WorkspaceContext.use(UUID.randomUUID())) {
                    assertThat(countEvents()).isZero();
                }
            }
            return i;
        });
    }

    private int countEvents() {
        return jdbc.sql("SELECT count(*) FROM outbox_events").query(Integer.class).single();
    }

    private UUID store() {
        return store(connect(workspace), UUID.randomUUID());
    }

    private static UUID store(JdbcTemplate jdbc, UUID id) {
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, aggregate_sequence, event_type,
                    schema_version, topic, partition_key, payload, correlation_id, occurred_at, status, attempt_count,
                    created_at, published_at)
                VALUES (?, 'PAYMENT', gen_random_uuid(), 1, 'TEST', 1, 'test', 'test', '{}', 'test', now(), 'PUBLISHED',
                    1, now(), now())
                """, id);
        return id;
    }

    private static int count(JdbcTemplate jdbc, UUID record) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE id = ?", Integer.class, record);
    }

    private JdbcTemplate connect(UUID workspace) {
        return database.asServiceIn(workspace);
    }
}
