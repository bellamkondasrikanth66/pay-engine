package com.payengine.reconciliation;

import java.util.UUID;

import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees about workspaces, whatever the application does. */
@IntegrationTest
class WorkspaceSeparationIT {

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private ReconciliationDatabase database;

    private final UUID workspace = UUID.randomUUID();

    private final UUID other = UUID.randomUUID();

    private JdbcTemplate service;

    @AfterEach
    void forgetTheWorkspaces() {
        database.clear();
    }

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
                "purged_workspaces", "test_runs", "test_run_postings");
    }

    @Test
    void recordsAreInvisibleFromEverywhereElse() {
        UUID record = store();

        assertThat(count(connect(workspace), record)).isEqualTo(1);
        assertThat(count(connect(other), record)).isZero();
        assertThat(count(connect(WorkspaceContext.DEVELOPMENT), record)).isZero();
        assertThat(count(connect(null), record)).as("a connection without a workspace").isZero();
        assertThat(connect(other).update("UPDATE ledger_snapshots SET amount = amount WHERE transaction_id = ?",
                record)).isZero();
    }

    @Test
    void nothingIsStoredWithoutAKnownWorkspace() {
        assertThatThrownBy(() -> store(connect(null), UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ledger_snapshots");
        assertThatThrownBy(() -> store(connect(UUID.randomUUID()), UUID.randomUUID()))
                .hasMessageContaining("fk_ledger_snapshots_workspace");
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
                .hasMessageContaining("fk_ledger_snapshots_workspace");
    }

    /** The one subject that all workspaces have in common has one result in each of them. */
    @Test
    void everyWorkspaceHasItsOwnIntegrityAndActiveRun() {
        for (UUID each : new UUID[] {workspace, other}) {
            assertThat(connect(each).update("""
                    INSERT INTO ledger_integrity (evidence_at, consistent, accounts_checked, transactions_checked,
                        system_funding, customer_liabilities, currency)
                    VALUES (now(), TRUE, 1, 1, 10, 10, 'USD')
                    """)).isEqualTo(1);
            startRun(each);
            assertThatThrownBy(() -> startRun(each)).hasMessageContaining("ux_reconciliation_runs_one_active");
        }
        assertThat(connect(workspace).queryForObject("SELECT count(*) FROM ledger_integrity", Integer.class)).isOne();

        workspaces.retire(workspace);
        assertThat(workspaces.purge(workspace)).as("a run is unfinished").isFalse();
    }

    private void startRun(UUID workspace) {
        connect(workspace).update("""
                INSERT INTO reconciliation_runs (id, run_type, triggered_by, status, cutoff, phase, correlation_id,
                    created_at)
                VALUES (gen_random_uuid(), 'FULL', 'SCHEDULE', 'REQUESTED', now(), 'PAYMENT_SCAN', 'test', now())
                """);
    }

    private UUID store() {
        return store(connect(workspace), UUID.randomUUID());
    }

    private static UUID store(JdbcTemplate jdbc, UUID id) {
        jdbc.update("""
                INSERT INTO ledger_snapshots (transaction_id, reference_id, transaction_type, amount, currency,
                    posted_at, projected_at)
                VALUES (?, gen_random_uuid(), 'TRANSFER', 10, 'USD', now(), now())
                """, id);
        return id;
    }

    private static int count(JdbcTemplate jdbc, UUID record) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_snapshots WHERE transaction_id = ?", Integer.class,
                record);
    }

    private JdbcTemplate connect(UUID workspace) {
        return database.asServiceIn(workspace);
    }
}
