package com.payengine.ledger.posting;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import com.payengine.ledger.idempotency.IdempotencyKey;
import com.payengine.ledger.idempotency.RequestFingerprint;
import com.payengine.ledger.journal.EntryType;
import com.payengine.ledger.journal.JournalTransaction;
import com.payengine.ledger.journal.JournalTransactionRepository;
import com.payengine.ledger.journal.LedgerEntry;
import com.payengine.ledger.journal.LedgerEntryRepository;
import com.payengine.ledger.journal.TransactionType;
import com.payengine.ledger.posting.Posting.PostingIdentity;

import org.springframework.stereotype.Service;

/**
 * Posts a new transaction that undoes an earlier one, which stays unchanged. A reversal
 * is a correction, so it is allowed for frozen accounts and does not call the account
 * service. It is rejected if the money has already been spent. A unique constraint, which
 * the engine handles, prevents a second reversal.
 */
@Service
class ReversalService {

    private final PostingEngine engine;

    private final JournalTransactionRepository transactions;

    private final LedgerEntryRepository entries;

    ReversalService(PostingEngine engine, JournalTransactionRepository transactions,
            LedgerEntryRepository entries) {
        this.engine = engine;
        this.transactions = transactions;
        this.entries = entries;
    }

    PostingResult reverse(IdempotencyKey key, UUID transactionId, ReversalRequest request) {
        PostingIdentity identity = new PostingIdentity(key,
                RequestFingerprint.of(TransactionType.REVERSAL, transactionId, request.referenceId(),
                        request.description()),
                request.referenceId());
        Optional<PostingResult> committed = engine.findCommitted(identity);
        if (committed.isPresent()) {
            return committed.get();
        }
        JournalTransaction original = transactions.findById(transactionId)
                .orElseThrow(() -> new LedgerException(ErrorCode.TRANSACTION_NOT_FOUND,
                        "Transaction " + transactionId + " was not found."));
        if (original.getTransactionType() == TransactionType.REVERSAL) {
            throw new LedgerException(ErrorCode.REVERSAL_NOT_ALLOWED, "A reversal cannot be reversed.");
        }
        List<LedgerEntry> originalEntries = entries.findByTransactionIdOrderByEntryNumber(transactionId);
        return engine.post(new Posting(identity, TransactionType.REVERSAL, original.getAmount(),
                request.description(),
                accountOf(originalEntries, EntryType.CREDIT),
                accountOf(originalEntries, EntryType.DEBIT),
                transactionId));
    }

    private static LedgerAccount accountOf(List<LedgerEntry> entries, EntryType entryType) {
        return entries.stream()
                .filter(entry -> entry.getEntryType() == entryType)
                .map(LedgerEntry::getAccount)
                .findFirst()
                .orElseThrow();
    }
}
