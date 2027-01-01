package com.payengine.ledger.verification;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.payengine.ledger.journal.TransactionType;
import com.payengine.ledger.metrics.LedgerMetrics;
import com.payengine.ledger.money.Currency;
import com.payengine.ledger.verification.IntegrityReport.BalanceDiscrepancy;
import com.payengine.ledger.verification.IntegrityReport.NegativeBalance;
import com.payengine.ledger.verification.IntegrityReport.UnbalancedTransaction;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets other services verify the journal without access to this database. It only reads, and
 * always reads the journal itself rather than anything derived from it.
 */
@Service
class LedgerVerification {

    private static final int LONGEST_LIST = 100;

    /** An account is reported only if exactly one was debited or credited. */
    private static final String TRANSACTIONS = """
            SELECT journal.id, journal.external_reference_id, journal.transaction_type, journal.amount,
                   journal.currency, journal.reversal_of, journal.created_at, sides.debited, sides.credited
            FROM journal_transactions journal
            LEFT JOIN LATERAL (
                SELECT CASE WHEN count(*) FILTER (WHERE entry.entry_type = 'DEBIT') = 1 THEN
                           (array_agg(account.external_account_id) FILTER (WHERE entry.entry_type = 'DEBIT'))[1]
                       END AS debited,
                       CASE WHEN count(*) FILTER (WHERE entry.entry_type = 'CREDIT') = 1 THEN
                           (array_agg(account.external_account_id) FILTER (WHERE entry.entry_type = 'CREDIT'))[1]
                       END AS credited
                FROM ledger_entries entry
                JOIN ledger_accounts account ON account.id = entry.ledger_account_id
                WHERE entry.journal_transaction_id = journal.id
            ) sides ON TRUE
            """;

    private final JdbcClient jdbc;

    private final LedgerMetrics metrics;

    LedgerVerification(JdbcClient jdbc, LedgerMetrics metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    /** Posted transactions never change, so the pages of one period always have the same content. */
    @Transactional(readOnly = true)
    public TransactionScanPage scan(TransactionScanRequest request) {
        ScanCursor after = request.after();
        List<VerificationTransaction> transactions = jdbc.sql(TRANSACTIONS + """
                WHERE journal.created_at < :to
                  AND (CAST(:from AS timestamptz) IS NULL OR journal.created_at >= :from)
                  AND (CAST(:afterTime AS timestamptz) IS NULL
                       OR (journal.created_at, journal.id) > (:afterTime, CAST(:afterId AS uuid)))
                ORDER BY journal.created_at, journal.id
                LIMIT :size
                """)
                .param("to", utc(request.to()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("from", utc(request.from()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("afterTime", after == null ? null : utc(after.time()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("afterId", after == null ? null : after.id(), Types.OTHER)
                .param("size", request.size())
                .query(LedgerVerification::toTransaction).list();
        VerificationTransaction last = transactions.size() < request.size() ? null : transactions.getLast();
        return new TransactionScanPage(transactions,
                last == null ? null : new ScanCursor(last.createdAt(), last.id()).toString());
    }

    /**
     * Everything that was posted with one of the references, is one of the transactions, or
     * reverses one of either. An empty answer proves that nothing is committed so far.
     */
    @Transactional(readOnly = true)
    public List<VerificationTransaction> findRelated(RelatedTransactionsRequest request) {
        return jdbc.sql("""
                WITH direct AS (
                    SELECT id FROM journal_transactions
                    WHERE external_reference_id = ANY(:references) OR id = ANY(:transactions)
                )
                """ + TRANSACTIONS + """
                WHERE journal.id IN (SELECT id FROM direct) OR journal.reversal_of IN (SELECT id FROM direct)
                   OR journal.reversal_of = ANY(:transactions)
                ORDER BY journal.created_at, journal.id
                """)
                .param("references", request.referenceId().toArray(UUID[]::new))
                .param("transactions", request.transactionId().toArray(UUID[]::new))
                .query(LedgerVerification::toTransaction).list();
    }

    /** All queries see the same moment, so a posting that commits meanwhile cannot look like an error. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public IntegrityReport checkIntegrity() {
        List<BalanceDiscrepancy> discrepancies = jdbc.sql("""
                SELECT discrepancy.ledger_account_id, account.external_account_id, discrepancy.recorded_balance,
                       discrepancy.journal_balance
                FROM balance_discrepancies discrepancy
                JOIN ledger_accounts account ON account.id = discrepancy.ledger_account_id
                ORDER BY discrepancy.ledger_account_id LIMIT :limit
                """).param("limit", LONGEST_LIST + 1)
                .query((row, number) -> new BalanceDiscrepancy(row.getObject(1, UUID.class),
                        row.getObject(2, UUID.class), row.getBigDecimal(3), row.getBigDecimal(4))).list();
        List<UnbalancedTransaction> unbalanced = jdbc.sql("""
                SELECT journal.id, journal.amount,
                       COALESCE(SUM(entry.amount) FILTER (WHERE entry.entry_type = 'DEBIT'), 0.00) AS debits,
                       COALESCE(SUM(entry.amount) FILTER (WHERE entry.entry_type = 'CREDIT'), 0.00) AS credits
                FROM journal_transactions journal
                LEFT JOIN ledger_entries entry ON entry.journal_transaction_id = journal.id
                GROUP BY journal.id, journal.amount
                HAVING COALESCE(SUM(entry.amount) FILTER (WHERE entry.entry_type = 'DEBIT'), 0) <> journal.amount
                    OR COALESCE(SUM(entry.amount) FILTER (WHERE entry.entry_type = 'CREDIT'), 0) <> journal.amount
                ORDER BY journal.id LIMIT :limit
                """).param("limit", LONGEST_LIST + 1)
                .query((row, number) -> new UnbalancedTransaction(row.getObject(1, UUID.class),
                        row.getBigDecimal(2), row.getBigDecimal(3), row.getBigDecimal(4))).list();
        List<NegativeBalance> negative = jdbc.sql("""
                SELECT account.id, account.external_account_id, recorded.balance
                FROM account_balances recorded
                JOIN ledger_accounts account ON account.id = recorded.ledger_account_id
                WHERE recorded.balance < 0 AND account.account_type = 'CUSTOMER_WALLET'
                ORDER BY account.id LIMIT :limit
                """).param("limit", LONGEST_LIST + 1)
                .query((row, number) -> new NegativeBalance(row.getObject(1, UUID.class),
                        row.getObject(2, UUID.class), row.getBigDecimal(3))).list();
        Totals totals = jdbc.sql("""
                SELECT now() AS checked_at, COUNT(*) AS accounts,
                       (SELECT COUNT(*) FROM journal_transactions) AS transactions,
                       COALESCE(SUM(recorded.balance) FILTER (WHERE account.account_type = 'SYSTEM_FUNDING'), 0.00)
                           AS funding,
                       COALESCE(SUM(recorded.balance) FILTER (WHERE account.account_type = 'CUSTOMER_WALLET'), 0.00)
                           AS liabilities
                FROM ledger_accounts account
                LEFT JOIN account_balances recorded ON recorded.ledger_account_id = account.id
                """).query((row, number) -> new Totals(instant(row, "checked_at"), row.getLong("accounts"),
                        row.getLong("transactions"), row.getBigDecimal("funding"), row.getBigDecimal("liabilities")))
                .single();
        metrics.checked(discrepancies.isEmpty() && unbalanced.isEmpty() && negative.isEmpty());
        return new IntegrityReport(totals.checkedAt(), totals.accounts(), totals.transactions(), totals.funding(),
                totals.liabilities(), Currency.USD, shorten(discrepancies), shorten(unbalanced), shorten(negative),
                discrepancies.size() > LONGEST_LIST || unbalanced.size() > LONGEST_LIST
                        || negative.size() > LONGEST_LIST);
    }

    private record Totals(Instant checkedAt, long accounts, long transactions, BigDecimal funding,
            BigDecimal liabilities) {
    }

    private static <T> List<T> shorten(List<T> items) {
        return items.size() <= LONGEST_LIST ? items : items.subList(0, LONGEST_LIST);
    }

    private static VerificationTransaction toTransaction(ResultSet row, int number) throws SQLException {
        return new VerificationTransaction(
                row.getObject("id", UUID.class),
                row.getObject("external_reference_id", UUID.class),
                TransactionType.valueOf(row.getString("transaction_type")),
                row.getBigDecimal("amount"),
                Currency.valueOf(row.getString("currency")),
                row.getObject("reversal_of", UUID.class),
                row.getObject("debited", UUID.class),
                row.getObject("credited", UUID.class),
                instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
