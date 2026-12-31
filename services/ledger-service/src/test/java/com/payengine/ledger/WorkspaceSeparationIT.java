package com.payengine.ledger;

import java.util.UUID;

import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees about workspaces, whatever the application does. */
@IntegrationTest
class WorkspaceSeparationIT {

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private LedgerDatabase database;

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
    }

    @Test
    void nothingIsStoredWithoutAKnownWorkspace() {
        assertThatThrownBy(() -> store(connect(null), UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ledger_accounts");
        assertThatThrownBy(() -> store(connect(UUID.randomUUID()), UUID.randomUUID()))
                .hasMessageContaining("fk_ledger_accounts_workspace");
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
                .hasMessageContaining("fk_ledger_accounts_workspace");
    }

    /** Not even the owner of the tables can remove single records, whether or not a workspace is retired. */
    @Test
    void recordsOfARetiredWorkspaceStayImmutable() {
        store();
        workspaces.retire(workspace);

        assertThatThrownBy(() -> connect(workspace).update("DELETE FROM ledger_accounts"))
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwnerIn(workspace).update("DELETE FROM ledger_accounts"))
                .hasMessageContaining("immutable");
    }

    @Test
    void everyWorkspaceHasFundingOfItsOwn() {
        for (UUID each : new UUID[] {workspace, other, WorkspaceContext.DEVELOPMENT}) {
            assertThat(connect(each).queryForList(
                    "SELECT id FROM ledger_accounts WHERE account_code = 'SYSTEM_FUNDING_USD'")).hasSize(1);
        }
    }

    /** Even code that ignored all other checks could not book money from one workspace to another. */
    @Test
    void noPostingCanReachAnAccountOfAnotherWorkspace() {
        JdbcTemplate foreign = connect(other);
        UUID stranger = foreign.queryForObject(
                "SELECT id FROM ledger_accounts WHERE account_code = 'SYSTEM_FUNDING_USD'", UUID.class);
        JdbcTemplate own = connect(workspace);
        TransactionTemplate transaction = LedgerDatabase.transactionOn(own);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            UUID journal = UUID.randomUUID();
            own.update("""
                    INSERT INTO journal_transactions (id, external_reference_id, transaction_type, currency, amount,
                        created_at)
                    VALUES (?, gen_random_uuid(), 'DEPOSIT', 'USD', 10, now())
                    """, journal);
            own.update("""
                    INSERT INTO ledger_entries (id, journal_transaction_id, ledger_account_id, entry_type, amount,
                        currency, created_at)
                    VALUES (gen_random_uuid(), ?, ?, 'DEBIT', 10, 'USD', now())
                    """, journal, stranger);
        })).hasMessageContaining("fk_ledger_entries_ledger_account");
    }

    private UUID store() {
        return store(connect(workspace), UUID.randomUUID());
    }

    private static UUID store(JdbcTemplate jdbc, UUID externalId) {
        jdbc.update("""
                INSERT INTO ledger_accounts (id, external_account_id, account_type, normal_balance, currency,
                    created_at)
                VALUES (gen_random_uuid(), ?, 'CUSTOMER_WALLET', 'CREDIT', 'USD', now())
                """, externalId);
        return externalId;
    }

    private static int count(JdbcTemplate jdbc, UUID record) {
        return jdbc.queryForObject("SELECT count(*) FROM ledger_accounts WHERE external_account_id = ?", Integer.class,
                record);
    }

    private JdbcTemplate connect(UUID workspace) {
        return database.asServiceIn(workspace);
    }
}
