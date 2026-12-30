package com.payengine.account.account;

import java.util.UUID;

import com.payengine.account.customer.CustomerNotFoundException;
import com.payengine.account.customer.CustomerRepository;
import com.payengine.account.exception.ConstraintViolations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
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

    private final TransactionTemplate transaction;

    public AccountService(AccountRepository accounts, CustomerRepository customers,
            AccountNumberGenerator accountNumbers, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.customers = customers;
        this.accountNumbers = accountNumbers;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Retries with a new number if the generated one is taken. Each attempt needs its own
     * transaction, because PostgreSQL aborts a transaction after a constraint violation.
     */
    public AccountResponse create(CreateAccountRequest request) {
        for (int attempt = 1; attempt <= MAX_NUMBER_ATTEMPTS; attempt++) {
            String accountNumber = accountNumbers.generate();
            try {
                AccountResponse account = transaction.execute(status -> insert(request, accountNumber));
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
        return AccountResponse.from(find(id));
    }

    @Transactional(readOnly = true)
    public AccountPageResponse search(AccountSearchRequest request) {
        return AccountPageResponse.from(accounts.findAll(request.toSpecification(), request.toPageable()));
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
            return AccountResponse.from(account);
        }
        account.changeStatus(status);
        accounts.saveAndFlush(account);
        log.atInfo()
                .addKeyValue("accountId", id)
                .addKeyValue("previousStatus", previous)
                .addKeyValue("newStatus", status)
                .log("Account status changed");
        return AccountResponse.from(account);
    }

    private AccountResponse insert(CreateAccountRequest request, String accountNumber) {
        if (!customers.existsById(request.customerId())) {
            throw new CustomerNotFoundException(request.customerId());
        }
        Account account = new Account(accountNumber, request.customerId(), request.accountType(), request.currency());
        return AccountResponse.from(accounts.saveAndFlush(account));
    }

    private Account find(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new AccountNotFoundException(id));
    }
}
