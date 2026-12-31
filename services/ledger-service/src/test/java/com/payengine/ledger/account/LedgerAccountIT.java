package com.payengine.ledger.account;

import java.util.List;
import java.util.UUID;

import com.payengine.ledger.support.AccountServiceStub;
import com.payengine.ledger.support.Concurrently;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class LedgerAccountIT {

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private AccountServiceStub accountService;

    private final UUID accountId = UUID.randomUUID();

    @Test
    void createsAccountWithZeroBalance() {
        accountService.hasAccount(accountId, "ACTIVE");

        Response created = ledger.provision(accountId);

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.<String>get("$.accountId")).isEqualTo(accountId.toString());
        assertThat(ledger.balance(accountId)).isEqualTo("0.00");
    }

    @Test
    void repeatedRequestReturnsTheSameAccount() {
        accountService.hasAccount(accountId, "ACTIVE");
        Response created = ledger.provision(accountId);

        Response repeated = ledger.provision(accountId);

        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body()).isEqualTo(created.body());
    }

    @Test
    void simultaneousRequestsCreateOneAccount() throws Exception {
        accountService.hasAccount(accountId, "ACTIVE");

        List<Response> responses = Concurrently.run(10, i -> ledger.provision(accountId));

        assertThat(responses).extracting(Response::status).containsOnlyOnce(201).containsOnly(200, 201);
        assertThat(responses).extracting(Response::body).containsOnly(responses.getFirst().body());
    }

    @Test
    void rejectsAccountThatDoesNotExist() {
        accountService.hasNoAccount(accountId);

        ledger.provision(accountId).assertProblem(404, "ACCOUNT_NOT_FOUND");
        ledger.read("/api/v1/ledger/accounts/{id}/balance", accountId)
                .assertProblem(404, "LEDGER_ACCOUNT_NOT_FOUND");
    }

    @Test
    void returnsSeveralBalancesWithoutAccountsThatHaveNone() {
        UUID funded = ledger.openAccount("120.50");
        UUID empty = ledger.openAccount("0");
        UUID unknown = UUID.randomUUID();

        Response balances = ledger.read("/api/v1/ledger/balances?accountId={a}&accountId={b}&accountId={c}", funded,
                unknown, empty);

        assertThat(balances.status()).isEqualTo(200);
        assertThat(balances.<List<String>>get("$[*].accountId"))
                .containsExactlyInAnyOrder(funded.toString(), empty.toString());
        assertThat(balances.body()).contains("\"balance\":120.50", "\"balance\":0.00");
        assertThat(balances.<List<String>>get("$[*].currency")).containsOnly("USD");
    }

    @Test
    void refusesInvalidRequestsForSeveralBalances() {
        String tooMany = ("accountId=" + accountId + "&").repeat(51);
        for (String query : List.of("", "accountId=", "accountId=1", tooMany)) {
            Response response = ledger.read("/api/v1/ledger/balances?" + query);

            response.assertProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<String>>get("$.errors[*].field")).containsOnly("accountId");
        }
    }

    @Test
    void createsNothingWhenAccountServiceIsUnavailable() {
        accountService.failsFor(accountId);

        ledger.provision(accountId).assertProblem(503, "ACCOUNT_SERVICE_UNAVAILABLE");
        ledger.read("/api/v1/ledger/accounts/{id}/balance", accountId)
                .assertProblem(404, "LEDGER_ACCOUNT_NOT_FOUND");
    }
}
