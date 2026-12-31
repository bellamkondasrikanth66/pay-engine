package com.payengine.reconciliation.support;

import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Direct connections to the test database, as each of its logins. They see the development workspace unless
 * another one is named.
 */
public class ReconciliationDatabase {

    private final String host;

    private final int port;

    ReconciliationDatabase(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public JdbcTemplate asOwner() {
        return connect("reconciliation_owner", "reconciliation_db");
    }

    public JdbcTemplate asService() {
        return connect("reconciliation_service", "reconciliation_db");
    }

    public JdbcTemplate connect(String user, String database) {
        return connect(user, database, WorkspaceContext.DEVELOPMENT);
    }

    /** The service's login in another workspace, or in none. */
    public JdbcTemplate asServiceIn(UUID workspace) {
        return connect("reconciliation_service", "reconciliation_db", workspace);
    }

    private JdbcTemplate connect(String user, String database, UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s?options=-c%%20payengine.workspace=%s".formatted(host, port, database,
                        workspace == null ? "" : workspace), user, "test"));
    }

    public int count(String table, String condition, Object... values) {
        return asOwner().queryForObject("SELECT count(*) FROM " + table + " WHERE " + condition, Integer.class, values);
    }

    /** Forgets all records, runs, findings and demo workspaces, which only a superuser of the test database can. */
    public void clear() {
        connect("postgres", "reconciliation_db").execute("SET session_replication_role = replica; "
                + "DELETE FROM case_history; DELETE FROM investigation_cases; DELETE FROM reconciliation_findings; "
                + "DELETE FROM operator_actions; DELETE FROM reconciliation_runs; DELETE FROM verification_queue; "
                + "DELETE FROM refund_snapshots; DELETE FROM payment_snapshots; DELETE FROM ledger_snapshots; "
                + "DELETE FROM ledger_integrity; DELETE FROM test_run_postings; DELETE FROM test_runs; "
                + "DELETE FROM workspaces WHERE kind = 'DEMO'");
    }

    public boolean isProcessed(UUID eventId) {
        return count("processed_events", "event_id = ?", eventId) == 1;
    }

    /** Makes storing matching rows fail. The trigger exists only in the test database. */
    public void failOnInsert(String table, String condition) {
        asOwner().execute("""
                CREATE OR REPLACE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        asOwner().execute("CREATE TRIGGER inject_failure BEFORE INSERT ON %s FOR EACH ROW WHEN (%s) "
                .formatted(table, condition) + "EXECUTE FUNCTION inject_failure()");
    }

    public void stopFailing() {
        asOwner().execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
    }

    /** Ends the service's connections and refuses new ones. */
    public void disconnectService() {
        JdbcTemplate admin = connect("postgres", "postgres");
        admin.execute("ALTER ROLE reconciliation_service CONNECTION LIMIT 0");
        admin.queryForList("SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                + "WHERE usename = 'reconciliation_service'");
    }

    public void reconnectService() {
        connect("postgres", "postgres").execute("ALTER ROLE reconciliation_service CONNECTION LIMIT -1");
    }
}
