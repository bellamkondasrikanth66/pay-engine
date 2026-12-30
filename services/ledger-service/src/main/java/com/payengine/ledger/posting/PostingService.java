package com.payengine.ledger.posting;

import java.util.Optional;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.account.LedgerAccountService;
import com.payengine.ledger.client.AccountClient;
import com.payengine.ledger.client.ExternalAccount;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.idempotency.RequestFingerprint;
import com.payengine.ledger.journal.TransactionType;
import com.payengine.ledger.money.Currency;
import com.payengine.ledger.money.Money;
import com.payengine.ledger.posting.Posting.PostingIdentity;

import org.springframework.stereotype.Service;

/**
 * Deposits and transfers. Accounts are checked with the account service before the
 * posting engine opens its transaction, so no lock is held during a remote call.
 */
@Service
class PostingService {

    private final PostingEngine engine;

    private final LedgerAccountService accountService;

    private final AccountClient accountClient;

    PostingService(PostingEngine engine, LedgerAccountService accountService, AccountClient accountClient) {
        this.engine = engine;
        this.accountService = accountService;
        this.accountClient = accountClient;
    }

    PostingResult deposit(IdempotencyKey key, DepositRequest request) {
        Money amount = Money.ofPosting(request.amount());
        Currency currency = Currency.parse(request.currency());
        PostingIdentity identity = new PostingIdentity(key,
                RequestFingerprint.of(TransactionType.DEPOSIT, request.accountId(), amount.amount(), currency,
                        request.referenceId(), request.description()),
                request.referenceId());

        Optional<PostingResult> committed = engine.findCommitted(identity);
        if (committed.isPresent()) {
            return committed.get();
        }
        LedgerAccount wallet = getActiveWallet(request.accountId(), currency);
        return engine.post(new Posting(identity, TransactionType.DEPOSIT, amount, request.description(),
                accountService.getSystemFunding(), wallet, null));
    }

    PostingResult transfer(IdempotencyKey key, TransferRequest request) {
        Money amount = Money.ofPosting(request.amount());
        Currency currency = Currency.parse(request.currency());
        if (request.sourceAccountId().equals(request.destinationAccountId())) {
            throw new LedgerException(ErrorCode.SAME_ACCOUNT_TRANSFER,
                    "The source and destination accounts must be different.");
        }
        PostingIdentity identity = new PostingIdentity(key,
                RequestFingerprint.of(TransactionType.TRANSFER, request.sourceAccountId(),
                        request.destinationAccountId(), amount.amount(), currency, request.referenceId(),
                        request.description()),
                request.referenceId());

        Optional<PostingResult> committed = engine.findCommitted(identity);
        if (committed.isPresent()) {
            return committed.get();
        }
        LedgerAccount source = getActiveWallet(request.sourceAccountId(), currency);
        LedgerAccount destination = getActiveWallet(request.destinationAccountId(), currency);
        return engine.post(new Posting(identity, TransactionType.TRANSFER, amount, request.description(),
                source, destination, null));
    }

    private LedgerAccount getActiveWallet(UUID accountId, Currency currency) {
        ExternalAccount account = accountClient.get(accountId);
        if (!account.isActive()) {
            throw new LedgerException(ErrorCode.ACCOUNT_FROZEN, "Account " + accountId + " is not active.");
        }
        if (Currency.parse(account.currency()) != currency) {
            throw new LedgerException(ErrorCode.UNSUPPORTED_CURRENCY,
                    "Account " + accountId + " does not use " + currency + ".");
        }
        return accountService.getWallet(accountId);
    }
}
