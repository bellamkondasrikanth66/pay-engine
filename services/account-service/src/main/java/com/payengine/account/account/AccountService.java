package com.payengine.account.account;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.account.customer.CustomerName;
import com.payengine.account.customer.CustomerNotFoundException;
import com.payengine.account.customer.CustomerRepository;
import com.payengine.account.exception.ConstraintViolations;
import com.payengine.account.wallet.WalletRequests;
import com.payengine.observability.Committed;
import com.payengine.workspace.access.DemoLimits;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private static final String UNIQUE_ACCOUNT_NUMBER = "uq_accounts_account_number";

    private static final int MAX_NUMBER_ATTEMPTS = 5;

    private final AccountRepository accounts;

    private final CustomerRepository customers;

    private final AccountNumberGenerator accountNumbers;

    private final WalletRequests walletRequests;

    private final TransactionTemplate transaction;

    private final DemoLimits limits;

    private final int maxAccounts;

    private final Counter created;

    public AccountService(AccountRepository accounts, CustomerRepository customers,
            AccountNumberGenerator accountNumbers, WalletRequests walletRequests,
            PlatformTransactionManager transactionManager, DemoLimits limits,
            @Value("${payengine.demo.max-accounts}") int maxAccounts, MeterRegistry meters) {
        this.accounts = accounts;
        this.customers = customers;
        this.accountNumbers = accountNumbers;
        this.walletRequests = walletRequests;
        this.transaction = new TransactionTemplate(transactionManager);
        this.limits = limits;
        this.maxAccounts = maxAccounts;
        this.created = meters.counter("payengine.accounts.created");
    }

    /**
     * Also requests the wallet, which the ledger service opens a moment later. An account can be
     * created while that service is unavailable.
     *
     * <p>Retries with a new number if the generated one is taken. Each attempt needs its own
     * transaction, because PostgreSQL aborts a transaction after a constraint violation.
     */
    public AccountResponse create(CreateAccountRequest request) {
        for (int attempt = 1; attempt <= MAX_NUMBER_ATTEMPTS; attempt++) {
            String accountNumber = accountNumbers.generate();
            try {
                AccountResponse account = transaction.execute(status -> insert(request, accountNumber));
                // Opening the first accounts of a demo workspace is a part of a larger transaction.
                Committed.count(created::increment);
                log.atInfo()
                        .addKeyValue("accountId", account.id())
                        .addKeyValue("customerId", account.customerId())
                        .log("Account created");
                return account;
            }
            catch (DataIntegrityViolationException ex) {
                if (!ConstraintViolations.isViolationOf(ex, UNIQUE_ACCOUNT_NUMBER)) {
                    throw ex;
                }
                log.atWarn().addKeyValue("attempt", attempt).log("Generated account number is already in use");
            }
        }
        throw new IllegalStateException("No unused account number found in " + MAX_NUMBER_ATTEMPTS + " attempts");
    }

    @Transactional(readOnly = true)
    public AccountResponse get(UUID id) {
        return describe(find(id));
    }

    @Transactional(readOnly = true)
    public AccountPageResponse search(AccountSearchRequest request) {
        Page<Account> page = accounts.findAll(request.toSpecification(), request.toPageable());
        return AccountPageResponse.from(page, findNames(page.map(Account::getCustomerId).toSet()));
    }

    /**
     * Requesting the current status succeeds without writing anything. If another request
     * changes the account first, the version check makes this one fail.
     */
    @Transactional
    public AccountResponse changeStatus(UUID id, AccountStatus status) {
        Account account = find(id);
        AccountStatus previous = account.getStatus();
        if (previous == status) {
            return describe(account);
        }
        account.changeStatus(status);
        accounts.saveAndFlush(account);
        log.atInfo()
                .addKeyValue("accountId", id)
                .addKeyValue("previousStatus", previous)
                .addKeyValue("newStatus", status)
                .log("Account status changed");
        return describe(account);
    }

    private AccountResponse insert(CreateAccountRequest request, String accountNumber) {
        if (!customers.existsById(request.customerId())) {
            throw new CustomerNotFoundException(request.customerId());
        }
        Account account = new Account(accountNumber, request.customerId(), request.accountType(), request.currency());
        accounts.saveAndFlush(account);
        walletRequests.add(account.getId());
        limits.count("ACCOUNT", maxAccounts, "new accounts");
        return describe(account);
    }

    private AccountResponse describe(Account account) {
        UUID customerId = account.getCustomerId();
        return AccountResponse.from(account, findNames(Set.of(customerId)).get(customerId));
    }

    /** One query for a whole page, whatever its size. */
    private Map<UUID, String> findNames(Set<UUID> customerIds) {
        return customers.findNames(customerIds).stream()
                .collect(Collectors.toMap(CustomerName::customerId, CustomerName::fullName));
    }

    private Account find(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
    }
}
