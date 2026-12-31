package com.payengine.payment.support;

import java.util.List;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Direct connections to the test database, as each of its logins. They see the development workspace unless
 * another one is named.
 */
public class PaymentDatabase {

    private final String host;

    private final int port;

    PaymentDatabase(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public JdbcTemplate asOwner() {
        return connect("payment_owner", "payment_db");
    }

    public JdbcTemplate asService() {
        return connect("payment_service", "payment_db");
    }

    public JdbcTemplate connect(String user, String database) {
        return connect(user, database, WorkspaceContext.DEVELOPMENT);
    }

    /** The service's login in another workspace, or in none. */
    public JdbcTemplate asServiceIn(UUID workspace) {
        return connect("payment_service", "payment_db", workspace);
    }

    public JdbcTemplate asOwnerIn(UUID workspace) {
        return connect("payment_owner", "payment_db", workspace);
    }

    private JdbcTemplate connect(String user, String database, UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s?options=-c%%20payengine.workspace=%s".formatted(host, port, database,
                        workspace == null ? "" : workspace), user, "test"));
    }

    public static TransactionTemplate transactionOn(JdbcTemplate jdbc) {
        return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    /**
     * Makes every matching change fail, which leaves the same stored state as a process that
     * stopped just before it. The triggers exist only in the test database.
     */
    public void failWhen(String table, String condition) {
        failWhen("UPDATE", table, condition);
    }

    /** The same for new rows. */
    public void failOnInsert(String table, String condition) {
        failWhen("INSERT", table, condition);
    }

    private void failWhen(String operation, String table, String condition) {
        asOwner().execute("""
                CREATE OR REPLACE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        asOwner().execute("CREATE TRIGGER inject_failure BEFORE %s ON %s FOR EACH ROW WHEN (%s) "
                .formatted(operation, table, condition) + "EXECUTE FUNCTION inject_failure()");
    }

    public void stopFailing() {
        asOwner().execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
    }

    /** Keeps unfinished work of earlier tests from being recovered during this one. */
    void postponeUnfinishedWork() {
        for (String table : List.of("payments", "refunds")) {
            asOwner().update("UPDATE %s SET lease_owner = NULL, lease_expires_at = NULL, next_retry_at = "
                    .formatted(table) + "'9999-01-01' WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL");
        }
    }

    public <T> T valueOf(String column, String table, Object id, Class<T> type) {
        return asOwner().queryForObject("SELECT %s FROM %s WHERE id = ?".formatted(column, table), type,
                UUID.fromString(id.toString()));
    }

    /** The types of a payment's events in sequence, after checking that the sequence has no gaps. */
    public List<String> events(String paymentId) {
        List<String> events = asOwner().queryForList("SELECT aggregate_sequence || ' ' || event_type FROM outbox_events "
                + "WHERE aggregate_id = ? ORDER BY aggregate_sequence", String.class, UUID.fromString(paymentId));
        for (int i = 0; i < events.size(); i++) {
            assertThat(events.get(i)).startsWith((i + 1) + " ");
        }
        return events.stream().map(event -> event.split(" ")[1]).toList();
    }

    public List<String> attempts(String paymentId) {
        return asOwner().queryForList("SELECT operation_type || ' ' || outcome FROM payment_attempts "
                + "WHERE payment_id = ? ORDER BY attempt_number", String.class, UUID.fromString(paymentId));
    }
}
