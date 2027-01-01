package com.payengine.ledger.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.ledger.metrics.LedgerMetrics;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.reversalBody;
import static com.payengine.ledger.support.LedgerTestClient.transferBody;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class LedgerVerificationIT {

    private static final String SCAN = "/internal/v1/ledger/verification/transactions";

    private static final String RELATED = SCAN + "/related";

    private static final String INTEGRITY = "/internal/v1/ledger/verification/integrity";

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private LedgerDatabase database;

    private UUID alice;

    private UUID bob;

    private Instant start;

    @BeforeEach
    void openAccounts() {
        start = Instant.now().truncatedTo(ChronoUnit.MICROS);
        alice = ledger.openAccount("100.00");
        bob = ledger.openAccount("0");
    }

    @Test
    void scanReturnsEveryTransactionOnceAndInOrder() {
        List<String> expected = new ArrayList<>(ids(scan(500, null)));
        for (int i = 0; i < 6; i++) {
            expected.add(ledger.transfer(alice, bob, "1.00").id());
        }

        List<String> found = new ArrayList<>();
        String cursor = null;
        do {
            Response page = scan(3, cursor);
            found.addAll(ids(page));
            cursor = page.get("$.nextCursor");
            // What is posted meanwhile has a later time, so it cannot shift the pages.
            ledger.transfer(bob, alice, "0.01");
        }
        while (cursor != null && found.size() < 7);

        assertThat(found).startsWith(expected.toArray(String[]::new)).doesNotHaveDuplicates();
    }

    @Test
    void scanEndsAtItsBoundary() {
        String before = ledger.transfer(alice, bob, "1.00").id();
        Instant boundary = Instant.parse(ledger.transfer(alice, bob, "1.00").get("$.createdAt"));

        List<String> ids = ids(ledger.read(SCAN + "?from={from}&to={to}&size=500", start, boundary));

        assertThat(ids).hasSize(2).last().isEqualTo(before);
    }

    @Test
    void scanDescribesTheAccountsWithoutFreeText() {
        UUID reference = UUID.randomUUID();
        String transfer = ledger.transfer(newKey(), transferBody(alice, bob, "40.00", reference)).id();

        Response page = scan(500, null);

        assertThat(page.<List<Map<String, Object>>>get("$.transactions[?(@.id == '" + transfer + "')]").getFirst())
                .containsEntry("referenceId", reference.toString()).containsEntry("type", "TRANSFER")
                .containsEntry("amount", 40.0).containsEntry("currency", "USD").containsEntry("reversalOf", null)
                .containsEntry("debitedAccountId", alice.toString())
                .containsEntry("creditedAccountId", bob.toString());
        Map<String, Object> deposit = page.<List<Map<String, Object>>>get("$.transactions[*]").getFirst();
        assertThat(deposit).containsEntry("type", "DEPOSIT").containsEntry("debitedAccountId", null)
                .containsEntry("creditedAccountId", alice.toString());
        assertThat(page.body()).doesNotContain("Rent").doesNotContain("description");
    }

    @Test
    void relatedTransactionsIncludeTheReversal() {
        UUID reference = UUID.randomUUID();
        UUID reversalReference = UUID.randomUUID();
        String transfer = ledger.transfer(newKey(), transferBody(alice, bob, "40.00", reference)).id();
        String reversal = ledger.reverse(newKey(), transfer, reversalBody(reversalReference)).id();

        assertThat(ledger.read(RELATED + "?referenceId={id}", reference).<List<String>>get("$[*].id"))
                .containsExactly(transfer, reversal);
        assertThat(ledger.read(RELATED + "?transactionId={id}", transfer).<List<String>>get("$[*].id"))
                .containsExactly(transfer, reversal);
        assertThat(ledger.read(RELATED + "?referenceId={id}", reversalReference).<List<String>>get("$[*].id"))
                .containsExactly(reversal);
        assertThat(ledger.read(RELATED + "?referenceId={id}", UUID.randomUUID()).body()).isEqualTo("[]");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            SCAN + "                                                                | to",
            SCAN + "?to=2026-01-01T00:00:00Z&from=2026-01-02T00:00:00Z              | to",
            SCAN + "?to=2026-01-01T00:00:00Z&size=501                               | size",
            SCAN + "?to=2026-01-01T00:00:00Z&after=nonsense                         | after",
            RELATED + "                                                             | referenceId",
            RELATED + "?referenceId=1                                               | referenceId"
    })
    void invalidRequestsAreRefused(String path, String field) {
        Response response = ledger.read(path);

        response.assertProblem(400, "VALIDATION_FAILED");
        assertThat(response.<String>get("$.errors[0].field")).startsWith(field);
    }

    @Test
    void consistentLedgerHasNothingToReport() {
        ledger.transfer(alice, bob, "40.00");

        Response report = ledger.read(INTEGRITY);

        assertThat(report.status()).isEqualTo(200);
        assertThat(report.<List<?>>get("$.balanceDiscrepancies")).isEmpty();
        assertThat(report.<List<?>>get("$.unbalancedTransactions")).isEmpty();
        assertThat(report.<List<?>>get("$.negativeBalances")).isEmpty();
        assertThat(report.<Double>get("$.systemFunding")).isPositive()
                .isEqualTo(report.<Double>get("$.customerLiabilities"));
        assertThat(report.<Boolean>get("$.truncated")).isFalse();
    }

    /**
     * The real tables do not allow such records. Temporary tables with the same names take
     * precedence on this one connection, so the queries run on them and nothing is damaged.
     */
    @Test
    void everyKindOfInconsistencyIsReported() {
        SingleConnectionDataSource connection = new SingleConnectionDataSource(open(), true);
        JdbcTemplate jdbc = new JdbcTemplate(connection);
        SimpleMeterRegistry measured = new SimpleMeterRegistry();
        try {
            String view = jdbc.queryForObject("SELECT pg_get_viewdef('balance_discrepancies'::regclass)", String.class);
            for (String table : List.of("ledger_accounts", "account_balances", "journal_transactions",
                    "ledger_entries")) {
                jdbc.execute("CREATE TEMP TABLE %1$s AS SELECT * FROM public.%1$s WHERE FALSE".formatted(table));
            }
            jdbc.execute("CREATE TEMP VIEW balance_discrepancies AS " + view);
            UUID funding = account(jdbc, null, "SYSTEM_FUNDING", "DEBIT", "100.00");
            UUID wrong = account(jdbc, alice, "CUSTOMER_WALLET", "CREDIT", "70.00");
            UUID negative = account(jdbc, bob, "CUSTOMER_WALLET", "CREDIT", "-5.00");
            UUID deposit = UUID.randomUUID();
            jdbc.update("INSERT INTO journal_transactions (id, amount) VALUES (?, 100.00)", deposit);
            entry(jdbc, deposit, funding, "DEBIT", "100.00");
            entry(jdbc, deposit, wrong, "CREDIT", "60.00");

            IntegrityReport report = new LedgerVerification(JdbcClient.create(connection),
                    new LedgerMetrics(measured)).checkIntegrity();

            assertThat(measured.get("payengine.ledger.integrity.checks").tag("result", "VIOLATED").counter().count())
                    .isEqualTo(1);

            assertThat(report.balanceDiscrepancies()).containsExactlyInAnyOrder(
                    new IntegrityReport.BalanceDiscrepancy(wrong, alice, new BigDecimal("70.00"),
                            new BigDecimal("60.00")),
                    new IntegrityReport.BalanceDiscrepancy(negative, bob, new BigDecimal("-5.00"), BigDecimal.ZERO));
            assertThat(report.unbalancedTransactions()).containsExactly(new IntegrityReport.UnbalancedTransaction(
                    deposit, new BigDecimal("100.00"), new BigDecimal("100.00"), new BigDecimal("60.00")));
            assertThat(report.negativeBalances()).containsExactly(
                    new IntegrityReport.NegativeBalance(negative, bob, new BigDecimal("-5.00")));
            assertThat(report.systemFunding()).isEqualByComparingTo("100.00");
            assertThat(report.customerLiabilities()).isEqualByComparingTo("65.00");
        }
        finally {
            connection.destroy();
        }
        assertThat(ledger.read(INTEGRITY).<List<?>>get("$.balanceDiscrepancies")).isEmpty();
    }

    private java.sql.Connection open() {
        try {
            return database.asOwner().getDataSource().getConnection();
        }
        catch (java.sql.SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static UUID account(JdbcTemplate jdbc, UUID externalId, String type, String side, String balance) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO ledger_accounts (id, external_account_id, account_type, normal_balance) "
                + "VALUES (?, ?, ?, ?)", id, externalId, type, side);
        jdbc.update("INSERT INTO account_balances (ledger_account_id, balance) VALUES (?, ?)", id,
                new BigDecimal(balance));
        return id;
    }

    private static void entry(JdbcTemplate jdbc, UUID transaction, UUID account, String side, String amount) {
        jdbc.update("INSERT INTO ledger_entries (id, journal_transaction_id, ledger_account_id, entry_type, amount) "
                + "VALUES (gen_random_uuid(), ?, ?, ?, ?)", transaction, account, side, new BigDecimal(amount));
    }

    private Response scan(int size, String cursor) {
        return cursor == null
                ? ledger.read(SCAN + "?from={from}&to={to}&size={size}", start, start.plusSeconds(3600), size)
                : ledger.read(SCAN + "?from={from}&to={to}&size={size}&after={after}", start, start.plusSeconds(3600),
                        size, cursor);
    }

    private static List<String> ids(Response page) {
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        return page.get("$.transactions[*].id");
    }
}
