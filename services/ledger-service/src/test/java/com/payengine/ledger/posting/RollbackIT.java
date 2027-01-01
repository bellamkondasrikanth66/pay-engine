package com.payengine.ledger.posting;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import com.payengine.observability.Measurements;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.transferBody;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Makes PostgreSQL fail in the middle of a posting. The failures come from temporary
 * triggers in the test database, so the application needs no test hooks. A sequence counts
 * the statements that reached a trigger, because sequences are not rolled back.
 */
@IntegrationTest
class RollbackIT {

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private LedgerDatabase database;

    @Autowired
    private Measurements measurements;

    private final String key = newKey();

    private final UUID reference = UUID.randomUUID();

    private UUID sender;

    private UUID recipient;

    @BeforeEach
    void openAccounts() {
        sender = ledger.openAccount("100");
        recipient = ledger.openAccount("0");
    }

    @AfterEach
    void removeFailures() {
        database.asOwner().execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
        database.asOwner().execute("DROP SEQUENCE IF EXISTS injected_calls");
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void failureAfterTheFirstEntryLeavesNothing() {
        failOn("INSERT", "ledger_entries", 2, "P0001");

        ledger.transfer(key, transferBody(sender, recipient, "10", reference)).assertProblem(500, "INTERNAL_ERROR");

        assertThat(statementsReached()).isEqualTo(2);
        assertNothingWasPosted();
    }

    @Test
    void failureAfterTheFirstBalanceUpdateLeavesNothing() {
        long posted = measurements.timed("payengine.ledger.postings");
        failOn("UPDATE", "account_balances", 2, "P0001");

        ledger.transfer(key, transferBody(sender, recipient, "10", reference)).assertProblem(500, "INTERNAL_ERROR");

        assertThat(statementsReached()).isEqualTo(2);
        assertNothingWasPosted();
        assertThat(measurements.timed("payengine.ledger.postings")).isEqualTo(posted);
    }

    @Test
    void failedRequestSucceedsWhenRetriedWithTheSameKey() {
        failOn("INSERT", "ledger_entries", 2, "P0001");
        String body = transferBody(sender, recipient, "10", reference);
        ledger.transfer(key, body).assertProblem(500, "INTERNAL_ERROR");
        removeFailures();

        assertThat(ledger.transfer(key, body).status()).isEqualTo(201);
        assertThat(ledger.balance(sender)).isEqualTo("90.00");
    }

    @Test
    void deadlockIsRetriedAsOneCompleteTransaction() {
        // 40P01 is the code PostgreSQL reports when it cancels a transaction to end a deadlock.
        failOn("UPDATE", "account_balances", 2, "40P01");
        long posted = measurements.timed("payengine.ledger.postings", "type", "TRANSFER");
        long contended = measurements.count("payengine.ledger.postings.contention");

        Response response = ledger.transfer(key, transferBody(sender, recipient, "10", reference));

        assertThat(response.status()).isEqualTo(201);
        assertThat(measurements.timed("payengine.ledger.postings", "type", "TRANSFER")).isEqualTo(posted + 1);
        assertThat(measurements.count("payengine.ledger.postings.contention")).isEqualTo(contended + 1);
        assertThat(database.countTransactions(reference)).isEqualTo(1);
        assertThat(ledger.balance(sender)).isEqualTo("90.00");
        assertThat(ledger.balance(recipient)).isEqualTo("10.00");
    }

    @Test
    void contentionThatDoesNotEndIsReportedAfterThreeAttempts() {
        failOn("INSERT", "ledger_entries", 0, "40P01");

        ledger.transfer(key, transferBody(sender, recipient, "10", reference)).assertProblem(503, "LEDGER_BUSY");

        assertThat(statementsReached()).isEqualTo(3);
        assertNothingWasPosted();
    }

    /** Fails the given call of the trigger, or every call if the number is zero. */
    private void failOn(String operation, String table, int call, String errorCode) {
        List.of(
                "CREATE SEQUENCE injected_calls",
                "GRANT USAGE ON SEQUENCE injected_calls TO ledger_service",
                """
                CREATE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                DECLARE
                    call BIGINT := nextval('injected_calls');
                BEGIN
                    IF %1$d IN (call, 0) THEN
                        RAISE EXCEPTION 'injected failure' USING ERRCODE = '%2$s';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """.formatted(call, errorCode),
                "CREATE TRIGGER inject_failure BEFORE %s ON %s FOR EACH ROW EXECUTE FUNCTION inject_failure()"
                        .formatted(operation, table)).forEach(database.asOwner()::execute);
    }

    private int statementsReached() {
        return database.asOwner().queryForObject("SELECT last_value FROM injected_calls", Integer.class);
    }

    private void assertNothingWasPosted() {
        assertThat(database.countTransactions(reference)).isZero();
        assertThat(database.asOwner().queryForObject(
                "SELECT count(*) FROM idempotency_records WHERE idempotency_key = ?", Integer.class, key)).isZero();
        assertThat(ledger.balance(sender)).isEqualTo("100.00");
        assertThat(ledger.balance(recipient)).isEqualTo("0.00");
        assertThat(ledger.read("/api/v1/ledger/accounts/{id}/entries", recipient).<Integer>get("$.totalElements"))
                .isZero();
    }
}
