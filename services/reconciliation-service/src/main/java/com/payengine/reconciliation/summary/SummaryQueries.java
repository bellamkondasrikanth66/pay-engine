package com.payengine.reconciliation.summary;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.payengine.reconciliation.finding.FindingCategory;
import com.payengine.reconciliation.summary.SummaryResponse.Amount;
import com.payengine.reconciliation.summary.SummaryResponse.LedgerState;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counts what is stored. All numbers of one summary belong to the same moment. Records,
 * findings and cases are counted separately, and each of them has one place within its kind.
 */
@Repository
class SummaryQueries {

    private final JdbcClient jdbc;

    SummaryQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SummaryResponse summarize() {
        Map<FindingCategory, List<Amount>> amounts = sumAmounts();
        LedgerState ledger = jdbc.sql("SELECT * FROM ledger_integrity")
                .query((row, number) -> new LedgerState(instant(row, "evidence_at"), row.getBoolean("consistent"),
                        row.getBigDecimal("system_funding"), row.getBigDecimal("customer_liabilities"),
                        row.getString("currency"))).optional().orElse(null);
        return jdbc.sql("""
                WITH records AS (
                    SELECT 'PAYMENT' AS source, NULL AS transaction_type, outcome, EXISTS (
                        SELECT FROM verification_queue
                        WHERE subject_type = 'PAYMENT' AND subject_id = payment_id) AS queued
                    FROM payment_snapshots
                    UNION ALL
                    SELECT 'LEDGER', transaction_type, outcome, EXISTS (
                        SELECT FROM verification_queue
                        WHERE subject_type = 'LEDGER_TRANSACTION' AND subject_id = transaction_id)
                    FROM ledger_snapshots
                ), judged AS (
                    -- A result from before the latest change does not count any more. A record with
                    -- a finding is counted as that finding, also while it is verified again.
                    SELECT source, transaction_type, outcome IS NOT NULL AS examined,
                        CASE WHEN outcome IS NULL OR outcome IN ('MATCHED', 'EXPECTED') AND queued THEN 'PENDING'
                            ELSE outcome END AS state
                    FROM records
                ), record_counts AS (
                    SELECT count(*) FILTER (WHERE examined AND source = 'PAYMENT') AS payments_examined,
                        count(*) FILTER (WHERE examined AND source = 'LEDGER') AS postings_examined,
                        count(*) FILTER (WHERE state = 'MATCHED' AND source = 'PAYMENT') AS matched,
                        count(*) FILTER (WHERE state = 'MATCHED' AND transaction_type = 'REVERSAL') AS reversals,
                        count(*) FILTER (WHERE state = 'EXPECTED') AS expected,
                        count(*) FILTER (WHERE state = 'PENDING') AS pending
                    FROM judged
                ), finding_counts AS (
                    SELECT count(*) FILTER (WHERE category = 'FINANCIAL_DISCREPANCY') AS financial,
                        count(*) FILTER (WHERE category = 'FINANCIAL_DISCREPANCY'
                            AND severity IN ('HIGH', 'CRITICAL')) AS high,
                        count(*) FILTER (WHERE category = 'INCONCLUSIVE') AS inconclusive,
                        count(*) FILTER (WHERE category = 'HISTORICAL_EXCEPTION') AS historical,
                        count(*) FILTER (WHERE category = 'VERIFIED_TEST_ARTIFACT') AS test_artifacts
                    FROM reconciliation_findings
                ), case_counts AS (
                    SELECT count(*) FILTER (WHERE closed_at IS NULL) AS open_cases,
                        count(*) FILTER (WHERE status = 'RESOLVED') AS resolved_cases,
                        count(*) FILTER (WHERE status = 'ACKNOWLEDGED_EXCEPTION') AS acknowledged_cases
                    FROM investigation_cases
                ), runs AS (
                    SELECT max(finished_at) FILTER (WHERE status = 'COMPLETED') AS successful,
                        max(finished_at) FILTER (WHERE status = 'COMPLETED' AND run_type = 'FULL') AS full_run,
                        (SELECT result FROM reconciliation_runs WHERE finished_at IS NOT NULL
                         ORDER BY finished_at DESC, id LIMIT 1) AS latest_result
                    FROM reconciliation_runs
                )
                SELECT *, financial + inconclusive + historical + test_artifacts + pending = 0
                    AND latest_result IS NOT DISTINCT FROM 'CLEAN' AS clean
                FROM record_counts, finding_counts, case_counts, runs
                """)
                .query((row, number) -> new SummaryResponse(row.getBoolean("clean"),
                        row.getLong("payments_examined"), row.getLong("postings_examined"), row.getLong("matched"),
                        row.getLong("reversals"), row.getLong("expected"), row.getLong("pending"),
                        row.getLong("financial"), row.getLong("high"), row.getLong("inconclusive"),
                        row.getLong("historical"), row.getLong("test_artifacts"), row.getLong("open_cases"),
                        row.getLong("resolved_cases"), row.getLong("acknowledged_cases"),
                        amounts.get(FindingCategory.FINANCIAL_DISCREPANCY), amounts.get(FindingCategory.INCONCLUSIVE),
                        amounts.get(FindingCategory.HISTORICAL_EXCEPTION),
                        amounts.get(FindingCategory.VERIFIED_TEST_ARTIFACT),
                        instant(row, "successful"), instant(row, "full_run"), row.getString("latest_result"),
                        ledger)).single();
    }

    /**
     * Several findings can be about the same money. It belongs to the first of their categories
     * in the order of the query, so a discrepancy is never hidden behind something accepted.
     */
    private Map<FindingCategory, List<Amount>> sumAmounts() {
        Map<FindingCategory, List<Amount>> amounts = new EnumMap<>(FindingCategory.class);
        for (FindingCategory category : FindingCategory.values()) {
            amounts.put(category, new ArrayList<>());
        }
        jdbc.sql("""
                WITH money AS (
                    SELECT DISTINCT ON (currency, root_id) currency, category, amount
                    FROM reconciliation_findings
                    WHERE category <> 'RESOLVED'
                    ORDER BY currency, root_id, array_position(
                        ARRAY['FINANCIAL_DISCREPANCY', 'INCONCLUSIVE', 'HISTORICAL_EXCEPTION',
                            'VERIFIED_TEST_ARTIFACT'], category::text),
                        amount DESC
                )
                SELECT category, currency, sum(amount) AS amount FROM money
                GROUP BY category, currency ORDER BY category, currency
                """)
                .query(row -> {
                    amounts.get(FindingCategory.valueOf(row.getString("category")))
                            .add(new Amount(row.getString("currency"), row.getBigDecimal("amount")));
                });
        return amounts;
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
