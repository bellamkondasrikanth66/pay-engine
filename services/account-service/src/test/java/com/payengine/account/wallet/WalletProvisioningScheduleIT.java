package com.payengine.account.wallet;

import java.time.Duration;
import java.time.Instant;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.payengine.account.IntegrationTest;
import com.payengine.account.account.AccountService;
import com.payengine.account.account.AccountType;
import com.payengine.account.account.CreateAccountRequest;
import com.payengine.account.account.Currency;
import com.payengine.account.customer.Customer;
import com.payengine.account.customer.CustomerRepository;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** The other tests start the work themselves. This one proves that nobody has to. */
@IntegrationTest
@TestPropertySource(properties = {"payengine.wallet-provisioning.enabled=true",
        "payengine.wallet-provisioning.poll-interval=20ms", "payengine.wallet-provisioning.initial-delay=20ms"})
class WalletProvisioningScheduleIT {

    private static final String WALLETS = "/internal/v1/ledger/accounts";

    @Autowired
    private AccountService accounts;

    @Autowired
    private CustomerRepository customers;

    @Autowired
    private WireMockServer ledger;

    @Test
    void walletIsRequestedAgainWithoutAnyoneAsking() {
        ledger.stubFor(post(urlEqualTo(WALLETS)).willReturn(ok()));

        accounts.create(new CreateAccountRequest(
                customers.save(new Customer("Ada", "Lopez", "schedule@example.com")).getId(),
                AccountType.CHECKING, Currency.USD));

        // The empty answers confirm nothing, so there has to be more than one request.
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (ledger.countRequestsMatching(postRequestedFor(urlEqualTo(WALLETS)).build()).getCount() < 3
                && Instant.now().isBefore(deadline)) {
            Thread.onSpinWait();
        }
        assertThat(ledger.countRequestsMatching(postRequestedFor(urlEqualTo(WALLETS)).build()).getCount())
                .isGreaterThanOrEqualTo(3);
    }
}
