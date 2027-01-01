package com.payengine.account.simulation;

import java.util.Locale;
import java.util.UUID;

import com.payengine.account.account.AccountResponse;
import com.payengine.account.account.AccountService;
import com.payengine.account.account.AccountType;
import com.payengine.account.account.CreateAccountRequest;
import com.payengine.account.account.Currency;
import com.payengine.account.customer.CreateCustomerRequest;
import com.payengine.account.customer.CustomerService;
import com.payengine.account.simulation.SimulationEvidence.Party;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Opens the two accounts of a run in the lab. New ones have no history that could influence a result. */
@Component
class LabAccounts {

    private final CustomerService customers;

    private final AccountService accounts;

    private final JdbcClient jdbc;

    LabAccounts(CustomerService customers, AccountService accounts, JdbcClient jdbc) {
        this.customers = customers;
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    Accounts open(UUID run) {
        return new Accounts(open("Payer", run), open("Receiver", run));
    }

    /** Finds what an interrupted attempt has left. The email address belongs to one run only. */
    private Party open(String role, UUID run) {
        String email = role.toLowerCase(Locale.ROOT) + "." + run + "@example.com";
        UUID customer = jdbc.sql("SELECT id FROM customers WHERE email = :email").param("email", email)
                .query(UUID.class).optional()
                .orElseGet(() -> customers.create(new CreateCustomerRequest("Simulation", role, email)).id());
        return jdbc.sql("SELECT id, account_number FROM accounts WHERE customer_id = :customer")
                .param("customer", customer)
                .query((row, number) -> new Party(row.getObject("id", UUID.class), "Simulation " + role,
                        row.getString("account_number")))
                .optional().orElseGet(() -> {
                    AccountResponse account = accounts.create(
                            new CreateAccountRequest(customer, AccountType.CHECKING, Currency.USD));
                    return new Party(account.id(), account.customerName(), account.accountNumber());
                });
    }

    record Accounts(Party source, Party destination) {
    }
}
