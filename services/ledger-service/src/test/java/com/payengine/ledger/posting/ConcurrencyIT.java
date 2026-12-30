package com.payengine.ledger.posting;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.ledger.support.Concurrently;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.transferBody;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class ConcurrencyIT {

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private LedgerDatabase database;

    @AfterEach
    void balancesMatchJournal() {
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void sameMoneyIsNeverSpentTwice() throws Exception {
        UUID sender = ledger.openAccount("500");
        UUID recipient = ledger.openAccount("0");

        List<Response> responses = Concurrently.run(100, i -> ledger.transfer(sender, recipient, "10"));

        assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(50);
        assertThat(responses).filteredOn(response -> response.status() != 201).hasSize(50)
                .allSatisfy(response -> response.assertProblem(422, "INSUFFICIENT_FUNDS"));
        assertThat(ledger.balance(sender)).isEqualTo("0.00");
        assertThat(ledger.balance(recipient)).isEqualTo("500.00");
    }

    @Test
    void oppositeTransfersDoNotDeadlock() throws Exception {
        UUID first = ledger.openAccount("1000");
        UUID second = ledger.openAccount("1000");
        long deadlocksBefore = deadlocks();

        List<Response> responses = Concurrently.run(40, i -> i % 2 == 0
                ? ledger.transfer(first, second, "3")
                : ledger.transfer(second, first, "1"));

        assertThat(responses).extracting(Response::status).containsOnly(201);
        assertThat(ledger.balance(first)).isEqualTo("960.00");
        assertThat(ledger.balance(second)).isEqualTo("1040.00");
        assertThat(deadlocks()).isEqualTo(deadlocksBefore);
    }

    @Test
    void noDepositIsLost() throws Exception {
        UUID account = ledger.openAccount("0");

        List<Response> responses = Concurrently.run(40, i -> ledger.deposit(account, "2.50"));

        assertThat(responses).extracting(Response::status).containsOnly(201);
        assertThat(ledger.balance(account)).isEqualTo("100.00");
    }

    @Test
    void identicalRequestsPostOnce() throws Exception {
        UUID sender = ledger.openAccount("100");
        UUID recipient = ledger.openAccount("0");
        String key = newKey();
        UUID reference = UUID.randomUUID();
        // The balance covers one transfer only, so a duplicate must be replayed, not rejected.
        String body = transferBody(sender, recipient, "100", reference);

        List<Response> responses = Concurrently.run(20, i -> ledger.transfer(key, body));

        assertThat(responses).extracting(Response::status).containsOnly(201);
        assertThat(responses).extracting(Response::body).containsOnly(responses.getFirst().body());
        assertThat(responses).extracting(Response::replayed).containsOnlyOnce("false");
        assertThat(database.countTransactions(reference)).isEqualTo(1);
        assertThat(ledger.balance(recipient)).isEqualTo("100.00");
    }

    @Test
    void oneReferencePostsOnceWithDifferentKeys() throws Exception {
        UUID sender = ledger.openAccount("100");
        UUID recipient = ledger.openAccount("0");
        String body = transferBody(sender, recipient, "10", UUID.randomUUID());

        List<Response> responses = Concurrently.run(10, i -> ledger.transfer(newKey(), body));

        assertThat(responses).extracting(Response::status).containsOnlyOnce(201).containsOnly(201, 409);
        assertThat(ledger.balance(sender)).isEqualTo("90.00");
    }

    @Test
    void oneKeyPostsOnceForDifferentRequests() throws Exception {
        UUID sender = ledger.openAccount("100");
        UUID recipient = ledger.openAccount("0");
        String key = newKey();

        List<Response> responses = Concurrently.run(10,
                i -> ledger.transfer(key, transferBody(sender, recipient, "10", UUID.randomUUID())));

        assertThat(responses).filteredOn(response -> response.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() != 201)
                .allSatisfy(response -> response.assertProblem(409, "IDEMPOTENCY_CONFLICT"));
        assertThat(ledger.balance(sender)).isEqualTo("90.00");
    }

    @Test
    void manySendersPayOneRecipient() throws Exception {
        UUID recipient = ledger.openAccount("0");
        List<UUID> senders = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            senders.add(ledger.openAccount("10"));
        }

        List<Response> responses = Concurrently.run(20, i -> ledger.transfer(senders.get(i), recipient, "7.50"));

        assertThat(responses).extracting(Response::status).containsOnly(201);
        assertThat(ledger.balance(recipient)).isEqualTo("150.00");
        assertThat(senders).allSatisfy(sender -> assertThat(ledger.balance(sender)).isEqualTo("2.50"));
    }

    private long deadlocks() {
        return database.asOwner().queryForObject(
                "SELECT deadlocks FROM pg_stat_database WHERE datname = 'ledger_db'", Long.class);
    }
}
