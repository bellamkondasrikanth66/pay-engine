package com.payengine.ledger.posting;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.support.AccountServiceStub;
import com.payengine.ledger.support.Concurrently;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.reversalBody;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class ReversalIT {

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private AccountServiceStub accountService;

    private UUID sender;

    private UUID recipient;

    @BeforeEach
    void openAccounts() {
        sender = ledger.openAccount("100");
        recipient = ledger.openAccount("0");
    }

    @AfterEach
    void balancesMatchJournal() {
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void reversesTransferWithOppositeEntries() {
        Response transfer = ledger.transfer(sender, recipient, "40");

        Response reversal = ledger.reverse(transfer.id());

        assertThat(reversal.status()).isEqualTo(201);
        assertThat(reversal.<String>get("$.type")).isEqualTo("REVERSAL");
        assertThat(reversal.<String>get("$.reversalOf")).isEqualTo(transfer.id());
        assertThat(reversal.<List<String>>get("$.entries[?(@.entryType == 'DEBIT')].accountId"))
                .containsExactly(recipient.toString());
        assertThat(reversal.<List<String>>get("$.entries[?(@.entryType == 'CREDIT')].accountId"))
                .containsExactly(sender.toString());
        assertThat(ledger.balance(sender)).isEqualTo("100.00");
        assertThat(ledger.balance(recipient)).isEqualTo("0.00");
        assertThat(ledger.read("/api/v1/ledger/transactions/{id}", transfer.id()).body()).isEqualTo(transfer.body());
    }

    @Test
    void reversesDeposit() {
        Response deposit = ledger.deposit(recipient, "25");

        assertThat(ledger.reverse(deposit.id()).status()).isEqualTo(201);

        assertThat(ledger.balance(recipient)).isEqualTo("0.00");
    }

    @Test
    void repeatedReversalIsReplayedOrRejected() {
        String transfer = ledger.transfer(sender, recipient, "40").id();
        String key = newKey();
        String body = reversalBody(UUID.randomUUID());
        Response reversal = ledger.reverse(key, transfer, body);

        Response replay = ledger.reverse(key, transfer, body);

        assertThat(replay.replayed()).isEqualTo("true");
        assertThat(replay.body()).isEqualTo(reversal.body());
        ledger.reverse(transfer).assertProblem(409, "ALREADY_REVERSED");
        assertThat(ledger.balance(sender)).isEqualTo("100.00");
    }

    @Test
    void simultaneousReversalsTakeEffectOnce() throws Exception {
        String transfer = ledger.transfer(sender, recipient, "40").id();
        // Enough for a second reversal to go through if nothing prevented it.
        ledger.deposit(recipient, "500");

        List<Response> responses = Concurrently.run(10, i -> ledger.reverse(transfer));

        assertThat(responses).extracting(Response::status).containsOnlyOnce(201).containsOnly(201, 409);
        assertThat(responses).filteredOn(response -> response.status() == 409)
                .allSatisfy(response -> response.assertProblem(409, "ALREADY_REVERSED"));
        assertThat(ledger.balance(sender)).isEqualTo("100.00");
        assertThat(ledger.balance(recipient)).isEqualTo("500.00");
    }

    @Test
    void rejectsReversalWhenTheMoneyIsSpent() {
        String transfer = ledger.transfer(sender, recipient, "40").id();
        ledger.transfer(recipient, ledger.openAccount("0"), "1");

        ledger.reverse(transfer).assertProblem(422, "INSUFFICIENT_FUNDS");

        assertThat(ledger.balance(sender)).isEqualTo("60.00");
        assertThat(ledger.balance(recipient)).isEqualTo("39.00");

        // The rejection left nothing behind, so the reversal works once the money is back.
        ledger.deposit(recipient, "1");
        assertThat(ledger.reverse(transfer).status()).isEqualTo(201);
    }

    @Test
    void rejectsReversalOfReversal() {
        String reversal = ledger.reverse(ledger.transfer(sender, recipient, "40").id()).id();

        ledger.reverse(reversal).assertProblem(422, "REVERSAL_NOT_ALLOWED");
    }

    @Test
    void rejectsPartialReversalInsteadOfReversingEverything() {
        String transfer = ledger.transfer(sender, recipient, "40").id();

        ledger.reverse(newKey(), transfer, "{\"referenceId\": \"" + UUID.randomUUID() + "\", \"amount\": 10}")
                .assertProblem(400, "VALIDATION_FAILED");

        assertThat(ledger.balance(sender)).isEqualTo("60.00");
    }

    @Test
    void reversesTransferOfFrozenAccount() {
        String transfer = ledger.transfer(sender, recipient, "40").id();
        accountService.hasAccount(recipient, "FROZEN");

        assertThat(ledger.reverse(transfer).status()).isEqualTo(201);
    }

    @Test
    void reportsUnknownTransaction() {
        ledger.reverse(UUID.randomUUID().toString()).assertProblem(404, "TRANSACTION_NOT_FOUND");
    }
}
