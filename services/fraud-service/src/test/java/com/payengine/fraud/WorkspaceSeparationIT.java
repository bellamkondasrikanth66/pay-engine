package com.payengine.fraud;

import java.util.UUID;

import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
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
    private FraudDatabase database;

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
                "purged_workspaces", "fraud_rules", "fraud_rule_versions", "fraud_ruleset");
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
                .isInstanceOf(DataAccessException.class).hasMessageContaining("risk_assessments");
        assertThatThrownBy(() -> store(connect(UUID.randomUUID()), UUID.randomUUID()))
                .hasMessageContaining("fk_risk_assessments_workspace");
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
                .hasMessageContaining("fk_risk_assessments_workspace");
    }

    /** Not even the owner of the tables can remove single records, whether or not a workspace is retired. */
    @Test
    void recordsOfARetiredWorkspaceStayImmutable() {
        store();
        workspaces.retire(workspace);

        assertThatThrownBy(() -> connect(workspace).update("DELETE FROM risk_assessments"))
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwnerIn(workspace).update("DELETE FROM risk_assessments"))
                .hasMessageContaining("immutable");
    }

    private UUID store() {
        return store(connect(workspace), UUID.randomUUID());
    }

    private static UUID store(JdbcTemplate jdbc, UUID id) {
        jdbc.update("""
                INSERT INTO risk_assessments (id, payment_id, source_account_id, destination_account_id, amount,
                    currency, request_fingerprint, risk_score, risk_level, decision, hard_blocked, explanation,
                    ruleset_version, assessment_timestamp, correlation_id)
                VALUES (?, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 10, 'USD', repeat('0', 64), 0,
                    'LOW', 'ALLOW', FALSE, 'None', 1, now(), 'test')
                """, id);
        return id;
    }

    private static int count(JdbcTemplate jdbc, UUID record) {
        return jdbc.queryForObject("SELECT count(*) FROM risk_assessments WHERE id = ?", Integer.class, record);
    }

    private JdbcTemplate connect(UUID workspace) {
        return database.asServiceIn(workspace);
    }
}
