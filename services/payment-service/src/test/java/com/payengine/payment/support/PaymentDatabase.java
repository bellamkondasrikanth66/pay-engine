package com.payengine.payment.support;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Direct connections to the test database, as each of its logins. */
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
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s".formatted(host, port, database), user, "test"));
    }

    public static TransactionTemplate transactionOn(JdbcTemplate jdbc) {
        return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    /**
     * Makes every matching change fail, which leaves the same stored state as a process that
     * stopped just before it. The triggers exist only in the test database.
     */
    public void failWhen(String table, String condition) {
        asOwner().execute("""
                CREATE OR REPLACE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        asOwner().execute("CREATE TRIGGER inject_failure BEFORE UPDATE ON %s FOR EACH ROW WHEN (%s) "
                .formatted(table, condition) + "EXECUTE FUNCTION inject_failure()");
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

    public List<String> attempts(String paymentId) {
        return asOwner().queryForList("SELECT operation_type || ' ' || outcome FROM payment_attempts "
                + "WHERE payment_id = ? ORDER BY attempt_number", String.class, UUID.fromString(paymentId));
    }
}
