package com.payengine.ledger.account;

import java.util.Optional;
import java.util.UUID;

import com.payengine.ledger.balance.AccountBalance;
import com.payengine.ledger.balance.AccountBalanceRepository;
import com.payengine.ledger.client.AccountClient;
import com.payengine.ledger.exception.ConstraintViolations;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import com.payengine.ledger.money.Currency;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class LedgerAccountService {

    private static final Logger log = LoggerFactory.getLogger(LedgerAccountService.class);

    private static final String SYSTEM_FUNDING_CODE = "SYSTEM_FUNDING_USD";

    private static final String UNIQUE_EXTERNAL_ACCOUNT = "uq_ledger_accounts_external_account_id";

    private final LedgerAccountRepository accounts;

    private final AccountBalanceRepository balances;

    private final AccountClient accountClient;

    private final TransactionTemplate transaction;

    public LedgerAccountService(LedgerAccountRepository accounts, AccountBalanceRepository balances,
            AccountClient accountClient, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.balances = balances;
        this.accountClient = accountClient;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Creates the wallet if it does not exist yet, however many requests ask for it. */
    public ProvisioningResult provision(UUID externalAccountId) {
        Optional<LedgerAccount> existing = accounts.findByExternalAccountId(externalAccountId);
        if (existing.isPresent()) {
            return new ProvisioningResult(LedgerAccountResponse.from(existing.get()), false);
        }
        Currency.parse(accountClient.get(externalAccountId).currency());
        try {
            LedgerAccount account = transaction.execute(status -> create(externalAccountId));
            log.atInfo().addKeyValue("accountId", externalAccountId).log("Ledger account created");
            return new ProvisioningResult(LedgerAccountResponse.from(account), true);
        }
        catch (DataIntegrityViolationException ex) {
            if (!ConstraintViolations.isViolationOf(ex, UNIQUE_EXTERNAL_ACCOUNT)) {
                throw ex;
            }
            return new ProvisioningResult(LedgerAccountResponse.from(getWallet(externalAccountId)), false);
        }
    }

    public LedgerAccount getWallet(UUID externalAccountId) {
        return accounts.findByExternalAccountId(externalAccountId)
                .orElseThrow(() -> new LedgerException(ErrorCode.LEDGER_ACCOUNT_NOT_FOUND,
                        "Account " + externalAccountId + " has no ledger account."));
    }

    public LedgerAccount getSystemFunding() {
        return accounts.findByAccountCode(SYSTEM_FUNDING_CODE)
                .orElseThrow(() -> new IllegalStateException(SYSTEM_FUNDING_CODE + " is missing"));
    }

    private LedgerAccount create(UUID externalAccountId) {
        LedgerAccount account = accounts.saveAndFlush(new LedgerAccount(externalAccountId));
        balances.save(new AccountBalance(account));
        return account;
    }

    public record ProvisioningResult(LedgerAccountResponse account, boolean created) {
    }
}
