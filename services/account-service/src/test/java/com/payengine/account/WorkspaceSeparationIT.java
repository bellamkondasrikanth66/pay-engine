package com.payengine.account;

import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees about workspaces, whatever the application does. */
@IntegrationTest
class WorkspaceSeparationIT {

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private Environment environment;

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
                "purged_workspaces", "demo_workspaces");
    }

    @Test
    void recordsAreInvisibleFromEverywhereElse() {
        UUID record = store();

        assertThat(count(connect(workspace), record)).isEqualTo(1);
        assertThat(count(connect(other), record)).isZero();
        assertThat(count(connect(WorkspaceContext.DEVELOPMENT), record)).isZero();
        assertThat(count(connect(null), record)).as("a connection without a workspace").isZero();
        assertThat(connect(other).update("UPDATE customers SET first_name = first_name WHERE id = ?", record)).isZero();
    }

    @Test
    void nothingIsStoredWithoutAKnownWorkspace() {
        assertThatThrownBy(() -> store(connect(null), UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("customers");
        assertThatThrownBy(() -> store(connect(UUID.randomUUID()), UUID.randomUUID()))
                .hasMessageContaining("fk_customers_workspace");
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
                .hasMessageContaining("fk_customers_workspace");
    }

    @Test
    void theSamePersonCanBeACustomerInEveryWorkspace() {
        String email = UUID.randomUUID() + "@example.com";
        for (UUID each : new UUID[] {workspace, other, WorkspaceContext.DEVELOPMENT}) {
            store(connect(each), UUID.randomUUID(), email);
        }
        assertThatThrownBy(() -> store(connect(workspace), UUID.randomUUID(), email))
                .hasMessageContaining("uq_customers_email");
    }

    @Test
    void noAccountCanBelongToACustomerOfAnotherWorkspace() {
        UUID customer = store();

        assertThatThrownBy(() -> connect(other).update("""
                INSERT INTO accounts (id, account_number, customer_id, account_type, currency, status, created_at,
                    updated_at, version)
                VALUES (gen_random_uuid(), 'PE000000000009', ?, 'CHECKING', 'USD', 'ACTIVE', now(), now(), 0)
                """, customer)).hasMessageContaining("fk_accounts_customer");
    }

    private UUID store() {
        return store(connect(workspace), UUID.randomUUID());
    }

    private static UUID store(JdbcTemplate jdbc, UUID id) {
        return store(jdbc, id, id + "@example.com");
    }

    private static UUID store(JdbcTemplate jdbc, UUID id, String email) {
        jdbc.update("""
                INSERT INTO customers (id, first_name, last_name, email, created_at, updated_at, version)
                VALUES (?, 'Ada', 'Lopez', ?, now(), now(), 0)
                """, id, email);
        return id;
    }

    private static int count(JdbcTemplate jdbc, UUID record) {
        return jdbc.queryForObject("SELECT count(*) FROM customers WHERE id = ?", Integer.class, record);
    }

    private JdbcTemplate connect(UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                environment.getRequiredProperty("spring.datasource.url") + "?options=-c%20payengine.workspace="
                        + (workspace == null ? "" : workspace),
                environment.getRequiredProperty("spring.datasource.username"),
                environment.getRequiredProperty("spring.datasource.password")));
    }
}
