package com.payengine.ledger.posting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.ledger.support.AccountServiceStub;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import com.payengine.observability.Measurements;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.ledger.support.LedgerTestClient.depositBody;
import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class PostingIT {

    @Autowired
    private Measurements measurements;

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private AccountServiceStub accountService;

    @Autowired
    private LedgerDatabase database;

    @AfterEach
    void balancesMatchJournal() {
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void depositDebitsFundingAndCreditsWallet() {
        UUID account = ledger.openAccount("0");
        BigDecimal fundingBefore = fundingBalance();

        Response deposit = ledger.deposit(account, "1000");

        assertThat(deposit.status()).isEqualTo(201);
        assertThat(deposit.location()).endsWith("/api/v1/ledger/transactions/" + deposit.id());
        assertThat(deposit.body()).contains("\"amount\":1000.00");
        assertThat(deposit.<String>get("$.entries[0].entryType")).isEqualTo("DEBIT");
        assertThat(deposit.<String>get("$.entries[0].accountCode")).isEqualTo("SYSTEM_FUNDING_USD");
        assertThat(deposit.<String>get("$.entries[1].entryType")).isEqualTo("CREDIT");
        assertThat(deposit.<String>get("$.entries[1].accountId")).isEqualTo(account.toString());
        assertThat(ledger.balance(account)).isEqualTo("1000.00");
        assertThat(fundingBalance()).isEqualByComparingTo(fundingBefore.add(new BigDecimal("1000")));
        assertThat(ledger.read("/api/v1/ledger/transactions/{id}", deposit.id()).body()).isEqualTo(deposit.body());
    }

    @Test
    void depositsAddUp() {
        UUID account = ledger.openAccount("0.10");

        ledger.deposit(account, "0.20");
        ledger.deposit(account, "99.70");

        assertThat(ledger.balance(account)).isEqualTo("100.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-5", "10.001", "100000000000000000", "1e400"})
    void rejectsInvalidAmounts(String amount) {
        UUID account = ledger.openAccount("0");

        ledger.deposit(account, amount).assertProblem(400, "INVALID_AMOUNT");

        assertThat(ledger.balance(account)).isEqualTo("0.00");
    }

    @Test
    void rejectsBalanceAboveTheLimit() {
        UUID account = ledger.openAccount("0");
        String remaining = new BigDecimal("99999999999999999.99").subtract(fundingBalance()).toPlainString();
        Response largest = ledger.deposit(account, remaining);
        assertThat(largest.status()).isEqualTo(201);
        try {
            ledger.deposit(account, "0.01").assertProblem(422, "BALANCE_LIMIT_EXCEEDED");
            assertThat(ledger.balance(account)).isEqualTo(remaining);
        }
        finally {
            // The funding account is shared, so make room for the other tests again.
            assertThat(ledger.reverse(largest.id()).status()).isEqualTo(201);
        }
    }

    @Test
    void rejectsUnsupportedCurrency() {
        UUID account = ledger.openAccount("0");

        ledger.deposit(newKey(), depositBody(account, "5", UUID.randomUUID()).replace("USD", "EUR"))
                .assertProblem(400, "UNSUPPORTED_CURRENCY");
    }

    @Test
    void rejectsFieldsItDoesNotKnow() {
        UUID account = ledger.openAccount("0");

        Response response = ledger.deposit(newKey(),
                depositBody(account, "5", UUID.randomUUID()).replace("{", "{\"balance\": 900, "));

        response.assertProblem(400, "VALIDATION_FAILED");
        assertThat(response.<String>get("$.errors[0].field")).isEqualTo("balance");
    }

    @Test
    void requiresValidIdempotencyKey() {
        String body = depositBody(ledger.openAccount("0"), "5", UUID.randomUUID());

        Response missing = ledger.send(post("/internal/v1/ledger/deposits"), body);
        missing.assertProblem(400, "VALIDATION_FAILED");
        assertThat(missing.<String>get("$.errors[0].field")).isEqualTo("Idempotency-Key");
        ledger.deposit("with space", body).assertProblem(400, "VALIDATION_FAILED");
        ledger.deposit("k".repeat(256), body).assertProblem(400, "VALIDATION_FAILED");
    }

    @Test
    void rejectsDepositToFrozenAccount() {
        UUID account = ledger.openAccount("0");
        accountService.hasAccount(account, "FROZEN");

        ledger.deposit(account, "5").assertProblem(422, "ACCOUNT_FROZEN");

        assertThat(ledger.balance(account)).isEqualTo("0.00");
    }

    @Test
    void transferDebitsSenderAndCreditsRecipient() {
        UUID sender = ledger.openAccount("1000");
        UUID recipient = ledger.openAccount("500");

        Response transfer = ledger.transfer(sender, recipient, "200.00");

        assertThat(transfer.status()).isEqualTo(201);
        assertThat(ledger.balance(sender)).isEqualTo("800.00");
        assertThat(ledger.balance(recipient)).isEqualTo("700.00");
        assertThat(transfer.<List<String>>get("$.entries[?(@.entryType == 'DEBIT')].accountId"))
                .containsExactly(sender.toString());
        assertThat(transfer.<List<String>>get("$.entries[?(@.entryType == 'CREDIT')].accountId"))
                .containsExactly(recipient.toString());
        assertThat(transfer.<List<Object>>get("$.entries[?(@.amount == 200.00)]")).hasSize(2);
    }

    @Test
    void transfersTheWholeBalance() {
        UUID sender = ledger.openAccount("75.25");
        UUID recipient = ledger.openAccount("0");

        assertThat(ledger.transfer(sender, recipient, "75.25").status()).isEqualTo(201);

        assertThat(ledger.balance(sender)).isEqualTo("0.00");
        assertThat(ledger.balance(recipient)).isEqualTo("75.25");
    }

    @Test
    void rejectsTransferWithoutEnoughFunds() {
        UUID sender = ledger.openAccount("10");
        UUID recipient = ledger.openAccount("0");
        long refused = measurements.count("payengine.ledger.requests.refused", "code", "INSUFFICIENT_FUNDS");

        ledger.transfer(sender, recipient, "10.01").assertProblem(422, "INSUFFICIENT_FUNDS");
        assertThat(measurements.count("payengine.ledger.requests.refused", "code", "INSUFFICIENT_FUNDS"))
                .isEqualTo(refused + 1);

        assertThat(ledger.balance(sender)).isEqualTo("10.00");
        assertThat(ledger.balance(recipient)).isEqualTo("0.00");
    }

    @Test
    void rejectsTransferToTheSameAccount() {
        UUID account = ledger.openAccount("10");

        ledger.transfer(account, account, "5").assertProblem(400, "SAME_ACCOUNT_TRANSFER");
    }

    @Test
    void rejectsTransferWithMissingAccount() {
        UUID account = ledger.openAccount("10");
        UUID missing = UUID.randomUUID();
        accountService.hasNoAccount(missing);
        UUID notProvisioned = UUID.randomUUID();
        accountService.hasAccount(notProvisioned, "ACTIVE");

        ledger.transfer(missing, account, "5").assertProblem(404, "ACCOUNT_NOT_FOUND");
        ledger.transfer(account, missing, "5").assertProblem(404, "ACCOUNT_NOT_FOUND");
        ledger.transfer(account, notProvisioned, "5").assertProblem(404, "LEDGER_ACCOUNT_NOT_FOUND");
    }

    @Test
    void rejectsTransferWithFrozenAccount() {
        UUID sender = ledger.openAccount("10");
        UUID recipient = ledger.openAccount("10");

        accountService.hasAccount(sender, "FROZEN");
        ledger.transfer(sender, recipient, "5").assertProblem(422, "ACCOUNT_FROZEN");

        accountService.hasAccount(sender, "ACTIVE");
        accountService.hasAccount(recipient, "FROZEN");
        ledger.transfer(sender, recipient, "5").assertProblem(422, "ACCOUNT_FROZEN");

        assertThat(ledger.balance(sender)).isEqualTo("10.00");
    }

    @Test
    void postsNothingWhenAccountServiceIsUnavailable() {
        UUID sender = ledger.openAccount("10");
        UUID recipient = ledger.openAccount("0");
        accountService.failsFor(recipient);

        ledger.transfer(sender, recipient, "5").assertProblem(503, "ACCOUNT_SERVICE_UNAVAILABLE");

        assertThat(ledger.balance(sender)).isEqualTo("10.00");
    }

    @Test
    void listsEntriesNewestFirstAcrossPages() {
        UUID account = ledger.openAccount("100");
        UUID other = ledger.openAccount("0");
        String transfer = ledger.transfer(account, other, "30").id();
        String deposit = ledger.deposit(account, "5").id();

        List<String> transactions = new ArrayList<>();
        for (int page = 0; page < 2; page++) {
            Response response = ledger.read("/api/v1/ledger/accounts/{id}/entries?size=2&page={page}", account, page);
            assertThat(response.<Integer>get("$.totalElements")).isEqualTo(3);
            transactions.addAll(response.get("$.content[*].transactionId"));
        }

        assertThat(transactions).hasSize(3).doesNotHaveDuplicates().startsWith(deposit, transfer);
        assertThat(ledger.read("/api/v1/ledger/accounts/{id}/entries", other).<String>get("$.content[0].description"))
                .isEqualTo("Rent");
        ledger.read("/api/v1/ledger/accounts/{id}/entries?size=101", account).assertProblem(400, "VALIDATION_FAILED");
    }

    @Test
    void reportsUnknownTransactions() {
        ledger.read("/api/v1/ledger/transactions/{id}", UUID.randomUUID()).assertProblem(404, "TRANSACTION_NOT_FOUND");
        ledger.read("/internal/v1/ledger/postings/{id}", UUID.randomUUID())
                .assertProblem(404, "TRANSACTION_NOT_FOUND");
    }

    private BigDecimal fundingBalance() {
        return database.asOwner().queryForObject("""
                SELECT balance FROM account_balances
                JOIN ledger_accounts ON id = ledger_account_id
                WHERE account_code = 'SYSTEM_FUNDING_USD'
                """, BigDecimal.class);
    }
}
