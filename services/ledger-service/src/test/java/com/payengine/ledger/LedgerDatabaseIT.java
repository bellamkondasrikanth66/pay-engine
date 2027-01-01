package com.payengine.ledger;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Rules that must hold even if the application has a bug. */
@IntegrationTest
class LedgerDatabaseIT {

    private static final UUID FUNDING = new UUID(0, 1);

    @Autowired
    private Flyway flyway;

    @Autowired
    private LedgerDatabase database;

    @Autowired
    private LedgerTestClient ledger;

    private JdbcTemplate service;

    private UUID wallet;

    private UUID otherWallet;

    @BeforeEach
    void createWallets() {
        service = database.asService();
        wallet = ledgerAccountOf(ledger.openAccount("100.00"));
        otherWallet = ledgerAccountOf(ledger.openAccount("0"));
    }

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
    }

    @Test
    void createsOneFundingAccount() {
        assertThat(service.queryForMap("SELECT * FROM ledger_accounts WHERE account_type = 'SYSTEM_FUNDING'"))
                .containsEntry("id", FUNDING)
                .containsEntry("account_code", "SYSTEM_FUNDING_USD")
                .containsEntry("normal_balance", "DEBIT")
                .containsEntry("currency", "USD");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ledger_entries SET amount = 1",
            "DELETE FROM ledger_entries",
            "TRUNCATE ledger_entries",
            "UPDATE journal_transactions SET amount = 1",
            "DELETE FROM journal_transactions",
            "UPDATE ledger_accounts SET currency = 'USD'",
            "DELETE FROM ledger_accounts"
    })
    void journalCannotBeChanged(String statement) {
        assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwner().execute(statement)).hasMessageContaining("immutable");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DELETE FROM account_balances",
            "UPDATE account_balances SET ledger_account_id = ledger_account_id",
            "UPDATE idempotency_records SET request_fingerprint = ''",
            "DELETE FROM idempotency_records",
            "UPDATE outbox_events SET payload = '{}'",
            "DELETE FROM outbox_events",
            "ALTER TABLE ledger_entries DISABLE TRIGGER ALL",
            "CREATE TABLE extra (id INT)",
            "SET session_replication_role = replica"
    })
    void serviceLoginHasOnlyThePrivilegesItNeeds(String statement) {
        assertThatThrownBy(() -> service.execute(statement))
                .hasMessageMatching("(?s).*(permission denied|must be owner).*");
    }

    @Test
    void ledgerLoginsCannotReachTheAccountDatabase() {
        for (String login : List.of("ledger_service", "ledger_owner")) {
            assertThatThrownBy(() -> database.connect(login, "account_db").execute("SELECT 1"))
                    .rootCause().hasMessageContaining("permission denied for database");
        }
    }

    @Test
    void acceptsBalancedTransaction() {
        UUID id = UUID.randomUUID();

        assertThat(commit(jdbc -> {
            insertTransaction(jdbc, id, "TRANSFER", "5.00", null);
            insertEntry(jdbc, id, wallet, "DEBIT", "5.00");
            insertEntry(jdbc, id, otherWallet, "CREDIT", "5.00");
            // This test bypasses the engine, so it must keep the balances correct itself.
            jdbc.update("UPDATE account_balances SET balance = balance - 5 WHERE ledger_account_id = ?", wallet);
            jdbc.update("UPDATE account_balances SET balance = balance + 5 WHERE ledger_account_id = ?", otherWallet);
            insertEvent(jdbc, id, "TRANSFER_POSTED");
        })).isNull();
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void rejectsTransactionWithoutItsEvent() {
        UUID id = UUID.randomUUID();

        assertThat(commit(jdbc -> {
            insertTransaction(jdbc, id, "TRANSFER", "5.00", null);
            insertEntry(jdbc, id, wallet, "DEBIT", "5.00");
            insertEntry(jdbc, id, otherWallet, "CREDIT", "5.00");
            insertEvent(jdbc, id, "DEPOSIT_POSTED");
        })).contains("has no event");
    }

    @Test
    void rejectsTransactionWithoutEntries() {
        assertThat(commit(jdbc -> insertTransaction(jdbc, UUID.randomUUID(), "TRANSFER", "5.00", null)))
                .contains("does not balance");
    }

    @Test
    void rejectsTransactionWithOneEntry() {
        UUID id = UUID.randomUUID();

        assertThat(commit(jdbc -> {
            insertTransaction(jdbc, id, "TRANSFER", "5.00", null);
            insertEntry(jdbc, id, wallet, "DEBIT", "5.00");
        })).contains("does not balance");
    }

    @Test
    void rejectsTransactionWithUnequalSides() {
        UUID id = UUID.randomUUID();

        assertThat(commit(jdbc -> {
            insertTransaction(jdbc, id, "TRANSFER", "5.00", null);
            insertEntry(jdbc, id, wallet, "DEBIT", "5.00");
            insertEntry(jdbc, id, otherWallet, "CREDIT", "4.99");
        })).contains("does not balance");
    }

    @Test
    void rejectsEntriesAddedToPostedTransaction() {
        UUID posted = service.queryForObject(
                "SELECT journal_transaction_id FROM ledger_entries WHERE ledger_account_id = ?", UUID.class, wallet);

        assertThat(commit(jdbc -> insertEntry(jdbc, posted, otherWallet, "CREDIT", "5.00")))
                .contains("does not balance");
    }

    @Test
    void rejectsReversalThatDoesNotMirrorTheOriginal() {
        UUID original = service.queryForObject(
                "SELECT journal_transaction_id FROM ledger_entries WHERE ledger_account_id = ?", UUID.class, wallet);
        UUID id = UUID.randomUUID();

        assertThat(commit(jdbc -> {
            insertTransaction(jdbc, id, "REVERSAL", "100.00", original);
            insertEntry(jdbc, id, otherWallet, "DEBIT", "100.00");
            insertEntry(jdbc, id, FUNDING, "CREDIT", "100.00");
        })).contains("not an exact reversal");
    }

    @Test
    void rejectsNegativeAndOpeningBalances() {
        assertThatThrownBy(() -> service.update(
                "UPDATE account_balances SET balance = -0.01 WHERE ledger_account_id = ?", wallet))
                .hasMessageContaining("ck_account_balances_not_negative");
        assertThatThrownBy(() -> service.update("""
                INSERT INTO account_balances (ledger_account_id, balance, currency, version, updated_at)
                VALUES (?, 50, 'USD', 0, now())
                """, UUID.randomUUID())).hasMessageContaining("must be zero");
    }

    @Test
    void discrepancyViewFindsBalanceThatDiffersFromJournal() {
        LedgerDatabase.transactionOn(service).executeWithoutResult(status -> {
            service.update("UPDATE account_balances SET balance = balance + 1 WHERE ledger_account_id = ?", wallet);

            assertThat(service.queryForList("SELECT ledger_account_id FROM balance_discrepancies", UUID.class))
                    .containsExactly(wallet);
            status.setRollbackOnly();
        });
    }

    /** Runs the work as the service's login and returns the error message, or null if it committed. */
    private String commit(Consumer<JdbcTemplate> work) {
        try {
            LedgerDatabase.transactionOn(service).executeWithoutResult(status -> work.accept(service));
            return null;
        }
        catch (RuntimeException ex) {
            return org.springframework.core.NestedExceptionUtils.getMostSpecificCause(ex).getMessage();
        }
    }

    private UUID ledgerAccountOf(UUID externalAccountId) {
        return database.asService().queryForObject(
                "SELECT id FROM ledger_accounts WHERE external_account_id = ?", UUID.class, externalAccountId);
    }

    private static void insertTransaction(JdbcTemplate jdbc, UUID id, String type, String amount, UUID reversalOf) {
        jdbc.update("""
                INSERT INTO journal_transactions
                    (id, external_reference_id, transaction_type, currency, amount, reversal_of, created_at)
                VALUES (?, ?, ?, 'USD', ?::numeric, ?, now())
                """, id, UUID.randomUUID(), type, amount, reversalOf);
    }

    private static void insertEvent(JdbcTemplate jdbc, UUID transaction, String type) {
        jdbc.update("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, aggregate_sequence, event_type,
                    schema_version, topic, partition_key, payload, correlation_id, occurred_at, status,
                    attempt_count, next_attempt_at, created_at)
                VALUES (gen_random_uuid(), 'LEDGER_TRANSACTION', ?, 1, ?, 1, 'test', 'test', '{}', 'test', now(),
                    'PENDING', 0, now(), now())
                """, transaction, type);
    }

    private static void insertEntry(JdbcTemplate jdbc, UUID transaction, UUID account, String type, String amount) {
        jdbc.update("""
                INSERT INTO ledger_entries
                    (id, journal_transaction_id, ledger_account_id, entry_type, amount, currency, created_at)
                VALUES (?, ?, ?, ?, ?::numeric, 'USD', now())
                """, UUID.randomUUID(), transaction, account, type, amount);
    }
}
