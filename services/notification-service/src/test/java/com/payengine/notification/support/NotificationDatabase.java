package com.payengine.notification.support;

import java.util.List;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Direct connections to the test database, as each of its logins. They see the development workspace unless
 * another one is named.
 */
public class NotificationDatabase {

    private final String host;

    private final int port;

    NotificationDatabase(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public JdbcTemplate asOwner() {
        return connect("notification_owner", "notification_db");
    }

    public JdbcTemplate asService() {
        return connect("notification_service", "notification_db");
    }

    public JdbcTemplate connect(String user, String database) {
        return connect(user, database, WorkspaceContext.DEVELOPMENT);
    }

    /** The service's login in another workspace, or in none. */
    public JdbcTemplate asServiceIn(UUID workspace) {
        return connect("notification_service", "notification_db", workspace);
    }

    private JdbcTemplate connect(String user, String database, UUID workspace) {
        return new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/%s?options=-c%%20payengine.workspace=%s".formatted(host, port, database,
                        workspace == null ? "" : workspace), user, "test"));
    }

    /** Each notification of an event as "account type channel". */
    public List<String> notificationsFor(UUID eventId) {
        return asOwner().queryForList("SELECT account_id || ' ' || notification_type || ' ' || channel "
                + "FROM notifications WHERE event_id = ?", String.class, eventId);
    }

    public boolean isProcessed(UUID eventId) {
        return asOwner().queryForObject("SELECT count(*) = 1 FROM processed_events WHERE event_id = ?", Boolean.class,
                eventId);
    }

    /** Makes storing matching notifications fail. The trigger exists only in the test database. */
    public void failOnNotification(String condition) {
        asOwner().execute("""
                CREATE OR REPLACE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        asOwner().execute("CREATE TRIGGER inject_failure BEFORE INSERT ON notifications FOR EACH ROW WHEN (%s) "
                .formatted(condition) + "EXECUTE FUNCTION inject_failure()");
    }

    public void stopFailing() {
        asOwner().execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
    }

    /** Ends the service's connections and refuses new ones. */
    public void disconnectService() {
        JdbcTemplate admin = connect("postgres", "postgres");
        admin.execute("ALTER ROLE notification_service CONNECTION LIMIT 0");
        admin.queryForList("SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                + "WHERE usename = 'notification_service'");
    }

    public void reconnectService() {
        connect("postgres", "postgres").execute("ALTER ROLE notification_service CONNECTION LIMIT -1");
    }
}
