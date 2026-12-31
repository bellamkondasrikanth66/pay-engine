package com.payengine.fraud.support;

import java.util.List;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Direct connections to the test database, as each of its logins. They see the development workspace unless
 * another one is named.
 */
public class FraudDatabase {

    private final String host;

    private final int port;

    FraudDatabase(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public JdbcTemplate asOwner() {
        return connect("fraud_owner", "fraud_db");
    }

    public JdbcTemplate asService() {
        return connect("fraud_service", "fraud_db");
    }

    public JdbcTemplate connect(String user, String database) {
        return connect(user, database, WorkspaceContext.DEVELOPMENT);
    }

    /** The service's login in another workspace, or in none. */
    public JdbcTemplate asServiceIn(UUID workspace) {
        return connect("fraud_service", "fraud_db", workspace);
    }

    public JdbcTemplate asOwnerIn(UUID workspace) {
        return connect("fraud_owner", "fraud_db", workspace);
    }

    private JdbcTemplate connect(String user, String database, UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s?options=-c%%20payengine.workspace=%s".formatted(host, port, database,
                        workspace == null ? "" : workspace), user, "test"));
    }

    public int count(String table, String condition, Object... values) {
        return asOwner().queryForObject("SELECT count(*) FROM " + table + " WHERE " + condition, Integer.class, values);
    }

    /** The outcome of a payment as "outcome reason qualifying", or null if there is none. */
    public List<String> outcome(UUID paymentId) {
        return asOwner().queryForList("SELECT outcome || ' ' || coalesce(outcome_reason, '-') || ' ' "
                + "|| qualifying_failure FROM payment_activity WHERE payment_id = ? AND outcome IS NOT NULL",
                String.class, paymentId);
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
        admin.execute("ALTER ROLE fraud_service CONNECTION LIMIT 0");
        admin.queryForList("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename = 'fraud_service'");
    }

    public void reconnectService() {
        connect("postgres", "postgres").execute("ALTER ROLE fraud_service CONNECTION LIMIT -1");
    }
}
