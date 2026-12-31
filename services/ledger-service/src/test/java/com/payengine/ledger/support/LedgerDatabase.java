package com.payengine.ledger.support;

import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Direct connections to the test database, as each of its logins. They see the development workspace unless
 * another one is named.
 */
public class LedgerDatabase {

    private final String host;

    private final int port;

    LedgerDatabase(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public JdbcTemplate asOwner() {
        return connect("ledger_owner", "ledger_db");
    }

    public JdbcTemplate asService() {
        return connect("ledger_service", "ledger_db");
    }

    public JdbcTemplate connect(String user, String database) {
        return connect(user, database, WorkspaceContext.DEVELOPMENT);
    }

    /** The service's login in another workspace, or in none. */
    public JdbcTemplate asServiceIn(UUID workspace) {
        return connect("ledger_service", "ledger_db", workspace);
    }

    public JdbcTemplate asOwnerIn(UUID workspace) {
        return connect("ledger_owner", "ledger_db", workspace);
    }

    private JdbcTemplate connect(String user, String database, UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s?options=-c%%20payengine.workspace=%s".formatted(host, port, database,
                        workspace == null ? "" : workspace), user, "test"));
    }

    public static TransactionTemplate transactionOn(JdbcTemplate jdbc) {
        return new TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
    }

    public int countTransactions(UUID referenceId) {
        return asOwner().queryForObject(
                "SELECT count(*) FROM journal_transactions WHERE external_reference_id = ?", Integer.class,
                referenceId);
    }

    public int countEvents(String condition) {
        return asOwner().queryForObject("SELECT count(*) FROM outbox_events WHERE " + condition, Integer.class);
    }
}
