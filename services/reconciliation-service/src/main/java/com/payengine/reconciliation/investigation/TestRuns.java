package com.payengine.reconciliation.investigation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Reports of test runs, which only the owner of the database can register. Nothing here depends
 * on an amount, and a time alone never proves anything.
 */
@Repository
class TestRuns {

    private final JdbcClient jdbc;

    TestRuns(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<TestRunEvidence> findNaming(UUID transaction) {
        return jdbc.sql("""
                SELECT run.*, posting.logged_at,
                    copy.reference_id = posting.reference_id AND copy.transaction_type = posting.transaction_type
                        AND copy.event_id IS NOT NULL AND copy.scanned_by_run IS NULL
                        AND copy.posted_at BETWEEN posting.logged_at - INTERVAL '1 minute'
                            AND posting.logged_at + INTERVAL '1 minute' AS matching
                FROM test_run_postings posting
                JOIN test_runs run ON run.id = posting.test_run_id
                JOIN ledger_snapshots copy ON copy.transaction_id = posting.transaction_id
                WHERE posting.transaction_id = :transaction
                ORDER BY run.registered_at, run.id
                """)
                .param("transaction", transaction)
                .query((row, number) -> new TestRunEvidence(row.getObject("id", UUID.class),
                        row.getString("test_class"), row.getString("source_commit"), row.getString("report_name"),
                        row.getString("report_sha256"), instant(row, "started_at"), instant(row, "finished_at"),
                        row.getString("registered_by"), instant(row, "registered_at"), instant(row, "logged_at"),
                        row.getBoolean("matching"))).list();
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
