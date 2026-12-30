package com.payengine.reconciliation.summary;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;

import com.payengine.reconciliation.summary.SummaryResponse.Amount;
import com.payengine.reconciliation.summary.SummaryResponse.LedgerState;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Counts what is stored. All numbers of one summary belong to the same moment. */
@Repository
class SummaryQueries {

    private final JdbcClient jdbc;

    SummaryQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SummaryResponse summarize() {
        List<Amount> amounts = jdbc.sql("""
                SELECT currency, sum(amount) AS amount FROM (
                    SELECT currency, root_id, max(amount) AS amount FROM reconciliation_findings
                    WHERE status = 'CONFIRMED' GROUP BY currency, root_id) AS money
                GROUP BY currency ORDER BY currency
                """)
                .query((row, number) -> new Amount(row.getString("currency"), row.getBigDecimal("amount"))).list();
        LedgerState ledger = jdbc.sql("SELECT * FROM ledger_integrity")
                .query((row, number) -> new LedgerState(instant(row, "evidence_at"), row.getBoolean("consistent"),
                        row.getBigDecimal("system_funding"), row.getBigDecimal("customer_liabilities"),
                        row.getString("currency"))).optional().orElse(null);
        return jdbc.sql("""
                WITH payments AS (
                    SELECT count(outcome) AS examined,
                        count(*) FILTER (WHERE outcome = 'MATCHED') AS matched,
                        count(*) FILTER (WHERE outcome = 'EXPECTED') AS expected,
                        count(*) FILTER (WHERE outcome IS NULL OR outcome IN ('PENDING', 'INCONCLUSIVE')) AS pending
                    FROM payment_snapshots
                ), postings AS (
                    SELECT count(outcome) AS examined,
                        count(*) FILTER (WHERE outcome = 'MATCHED' AND transaction_type = 'REVERSAL') AS reversals,
                        count(*) FILTER (WHERE outcome = 'EXPECTED') AS expected,
                        count(*) FILTER (WHERE outcome IS NULL OR outcome IN ('PENDING', 'INCONCLUSIVE')) AS pending
                    FROM ledger_snapshots
                ), findings AS (
                    SELECT count(*) FILTER (WHERE status = 'CONFIRMED') AS confirmed,
                        count(*) FILTER (WHERE status = 'CONFIRMED' AND severity IN ('HIGH', 'CRITICAL')) AS high,
                        count(*) FILTER (WHERE status = 'ACKNOWLEDGED') AS acknowledged
                    FROM reconciliation_findings
                ), runs AS (
                    SELECT max(finished_at) FILTER (WHERE status = 'COMPLETED') AS successful,
                        max(finished_at) FILTER (WHERE status = 'COMPLETED' AND run_type = 'FULL') AS full_run
                    FROM reconciliation_runs
                )
                SELECT payments.examined AS payments_examined, postings.examined AS postings_examined,
                    payments.matched, postings.reversals, payments.expected + postings.expected AS expected,
                    payments.pending + postings.pending AS pending, findings.*, runs.*,
                    (SELECT count(*) FROM investigation_cases WHERE closed_at IS NULL) AS open_cases,
                    (SELECT result FROM reconciliation_runs WHERE finished_at IS NOT NULL
                     ORDER BY finished_at DESC, id LIMIT 1) AS latest_result
                FROM payments, postings, findings, runs
                """)
                .query((row, number) -> new SummaryResponse(row.getLong("payments_examined"),
                        row.getLong("postings_examined"), row.getLong("matched"), row.getLong("reversals"),
                        row.getLong("expected"), row.getLong("pending"), row.getLong("confirmed"),
                        row.getLong("high"), row.getLong("acknowledged"), row.getLong("open_cases"), amounts,
                        instant(row, "successful"), instant(row, "full_run"), row.getString("latest_result"),
                        ledger)).single();
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
