package com.payengine.notification;

import java.util.UUID;

import com.payengine.notification.support.IntegrationTest;
import com.payengine.notification.support.NotificationDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rules that must hold even if the application has a bug. */
@IntegrationTest
class NotificationDatabaseIT {

    @Autowired
    private Flyway flyway;

    @Autowired
    private NotificationDatabase database;

    private JdbcTemplate service;

    private final UUID event = UUID.randomUUID();

    private final UUID account = UUID.randomUUID();

    @BeforeEach
    void storeEventAndNotification() {
        service = database.asService();
        service.update("INSERT INTO processed_events VALUES ('test', ?, 'PAYMENT_COMPLETED', gen_random_uuid(), 1, now())",
                event);
        insert(event, account, "PAYMENT_COMPLETED", "IN_APP");
    }

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4");
    }

    @Test
    void refusesSecondNotificationForTheSameEventAccountTypeAndChannel() {
        assertThatThrownBy(() -> insert(event, account, "PAYMENT_COMPLETED", "IN_APP"))
                .hasMessageContaining("uq_notifications_event_recipient");

        insert(event, UUID.randomUUID(), "PAYMENT_RECEIVED", "IN_APP");
        insert(event, account, "PAYMENT_COMPLETED", "EMAIL_SIMULATED");
        assertThat(database.notificationsFor(event)).hasSize(3);
    }

    @Test
    void refusesSecondRecordOfTheSameEventForOneConsumerOnly() {
        String insert = "INSERT INTO processed_events VALUES (?, ?, 'PAYMENT_COMPLETED', gen_random_uuid(), 1, now())";

        assertThatThrownBy(() -> service.update(insert, "test", event)).hasMessageContaining("pk_processed_events");
        assertThat(service.update(insert, "another-consumer", event)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE notifications SET message = 'changed'",
            "UPDATE notifications SET account_id = gen_random_uuid()",
            "DELETE FROM notifications",
            "UPDATE processed_events SET event_id = gen_random_uuid()",
            "DELETE FROM processed_events",
            "TRUNCATE processed_events",
            "CREATE TABLE notes (id INTEGER)"
    })
    void serviceCannotRewriteHistory(String statement) {
        assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "status = 'READ'                 | ck_notifications_read",
            "read_at = now()                 | ck_notifications_read",
            "status = 'SENT'                 | ck_notifications_status"
    })
    void refusesContradictoryStatus(String change, String constraint) {
        assertThatThrownBy(() -> service.update("UPDATE notifications SET " + change + " WHERE event_id = ?", event))
                .hasMessageContaining(constraint);
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,IN_APP,ck_notifications_type", "PAYMENT_COMPLETED,EMAIL,ck_notifications_channel"})
    void refusesUnknownTypesAndChannels(String type, String channel, String constraint) {
        assertThatThrownBy(() -> insert(UUID.randomUUID(), account, type, channel)).hasMessageContaining(constraint);
    }

    @ParameterizedTest
    @CsvSource({
            "notification_service,payment_db", "notification_service,ledger_db", "notification_service,account_db",
            "notification_owner,payment_db", "payment_service,notification_db", "ledger_service,notification_db",
            "account_service,notification_db"
    })
    void servicesCannotConnectToEachOthersDatabases(String user, String other) {
        JdbcTemplate connection = database.connect(user, other);

        assertThatThrownBy(() -> connection.execute("SELECT 1")).rootCause()
                .hasMessageContaining("permission denied for database");
    }

    private void insert(UUID eventId, UUID accountId, String type, String channel) {
        service.update("""
                INSERT INTO notifications (id, event_id, account_id, payment_id, notification_type, channel, title,
                    message, status, correlation_id, occurred_at, created_at)
                VALUES (gen_random_uuid(), ?, ?, gen_random_uuid(), ?, ?, 'title', 'message', 'DELIVERED', 'test',
                    now(), now())
                """, eventId, accountId, type, channel);
    }
}
