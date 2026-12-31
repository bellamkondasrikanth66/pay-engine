package com.payengine.reconciliation;

import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the service may do in its own database, and that it can do nothing in the others. */
@IntegrationTest
class ReconciliationDatabaseIT {

    @Autowired
    private Flyway flyway;

    @Autowired
    private ReconciliationDatabase database;

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7");
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"account_db", "ledger_db", "payment_db", "notification_db", "fraud_db"})
    void cannotConnectToAnotherServicesDatabase(String other) {
        assertThatThrownBy(() -> database.connect("reconciliation_service", other).execute("SELECT 1"))
                .hasStackTraceContaining("permission denied for database");
        assertThatThrownBy(() -> database.connect("reconciliation_owner", other).execute("SELECT 1"))
                .hasStackTraceContaining("permission denied for database");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATE TABLE extra (id INTEGER)", "DROP TABLE case_history",
            "ALTER TABLE reconciliation_findings DISABLE TRIGGER ALL", "TRUNCATE reconciliation_runs",
            "DELETE FROM payment_snapshots", "DELETE FROM processed_events",
            "UPDATE processed_events SET event_type = 'X'"})
    void serviceCannotChangeTheSchemaOrRemoveRecords(String statement) {
        assertThatThrownBy(() -> database.asService().execute(statement))
                .hasStackTraceContaining(statement.startsWith("CREATE") || !statement.matches("(DROP|ALTER).*")
                        ? "permission denied" : "must be owner");
    }
}
