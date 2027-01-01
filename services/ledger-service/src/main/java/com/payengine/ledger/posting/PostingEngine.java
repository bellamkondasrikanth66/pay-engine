package com.payengine.ledger.posting;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.payengine.ledger.account.LedgerAccount;
import com.payengine.ledger.balance.AccountBalance;
import com.payengine.ledger.event.LedgerEvents;
import com.payengine.ledger.exception.ConstraintViolations;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import com.payengine.ledger.idempotency.IdempotencyRecord;
import com.payengine.ledger.idempotency.IdempotencyRecordRepository;
import com.payengine.ledger.journal.EntryType;
import com.payengine.ledger.journal.JournalTransaction;
import com.payengine.ledger.journal.JournalTransactionRepository;
import com.payengine.ledger.journal.LedgerEntry;
import com.payengine.ledger.journal.TransactionResponse;
import com.payengine.ledger.metrics.LedgerMetrics;
import com.payengine.ledger.posting.Posting.PostingIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only code that posts to the journal or changes a balance. Each posting is one
 * database transaction, so either all of its effects are committed or none are.
 */
@Component
class PostingEngine {

    private static final Logger log = LoggerFactory.getLogger(PostingEngine.class);

    private static final int MAX_ATTEMPTS = 3;

    private static final String UNIQUE_REVERSAL = "uq_journal_transactions_reversal_of";

    private final PostingRepository postings;

    private final IdempotencyRecordRepository idempotencyRecords;

    private final JournalTransactionRepository transactions;

    private final LedgerEvents events;

    private final JsonMapper json;

    private final TransactionTemplate databaseTransaction;

    private final LedgerMetrics metrics;

    PostingEngine(PostingRepository postings, IdempotencyRecordRepository idempotencyRecords,
            JournalTransactionRepository transactions, LedgerEvents events, JsonMapper json,
            PlatformTransactionManager transactionManager, LedgerMetrics metrics) {
        this.postings = postings;
        this.idempotencyRecords = idempotencyRecords;
        this.transactions = transactions;
        this.events = events;
        this.json = json;
        this.databaseTransaction = new TransactionTemplate(transactionManager);
        // Enough because every balance is locked before it is read. See ADR 005.
        this.databaseTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.metrics = metrics;
    }

    /**
     * Returns the committed result of an identical earlier request. Callers check this
     * before validating accounts, because a replay must not depend on their current state.
     */
    Optional<PostingResult> findCommitted(PostingIdentity identity) {
        // Look for the reference before the key. Both are committed together, so if an identical
        // request commits between the two queries, its key is found and this is a replay.
        boolean referenceUsed = transactions.existsByExternalReferenceId(identity.referenceId());
        Optional<IdempotencyRecord> record = idempotencyRecords.findById(identity.key().value());
        if (record.isPresent()) {
            if (!record.get().getRequestFingerprint().equals(identity.fingerprint())) {
                throw new LedgerException(ErrorCode.IDEMPOTENCY_CONFLICT,
                        "This idempotency key was already used for a different request.");
            }
            TransactionResponse result = json.readValue(record.get().getRecordedResult(), TransactionResponse.class);
            metrics.replayed();
            return Optional.of(new PostingResult(result, true));
        }
        if (referenceUsed) {
            throw new LedgerException(ErrorCode.DUPLICATE_REFERENCE,
                    "Reference " + identity.referenceId() + " was already used with another idempotency key.");
        }
        return Optional.empty();
    }

    /**
     * Posts, or returns the earlier result if an identical request committed first. Only
     * database contention is retried, always as a complete new transaction.
     */
    PostingResult post(Posting posting) {
        long start = System.nanoTime();
        for (int attempt = 1; ; attempt++) {
            try {
                TransactionResponse result = databaseTransaction.execute(status -> postInTransaction(posting));
                metrics.posted(posting.type(), Duration.ofNanos(System.nanoTime() - start));
                log.atInfo()
                        .addKeyValue("transactionId", result.id())
                        .addKeyValue("referenceId", result.referenceId())
                        .addKeyValue("transactionType", result.type())
                        .log("Transaction posted");
                return new PostingResult(result, false);
            }
            catch (DataIntegrityViolationException ex) {
                return resolveViolation(posting, ex);
            }
            catch (ConcurrencyFailureException ex) {
                metrics.contended();
                if (attempt == MAX_ATTEMPTS) {
                    throw ex;
                }
                log.atWarn()
                        .addKeyValue("referenceId", posting.identity().referenceId())
                        .addKeyValue("attempt", attempt)
                        .log("Retrying a posting after database contention");
                pause(attempt);
            }
        }
    }

    private TransactionResponse postInTransaction(Posting posting) {
        LedgerAccount debited = posting.debited();
        LedgerAccount credited = posting.credited();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        JournalTransaction transaction = new JournalTransaction(UUID.randomUUID(), posting.identity().referenceId(),
                posting.type(), posting.amount(), posting.description(), posting.reversalOf(), now);
        TransactionResponse result = TransactionResponse.of(transaction, debited, credited);

        // The result is known in advance, so it is stored with the claim. If a later step
        // fails, the rollback removes both.
        postings.claim(transaction, new IdempotencyRecord(posting.identity().key(), posting.type(),
                posting.identity().fingerprint(), transaction.getId(), json.writeValueAsString(result), now));

        List<AccountBalance> balances = postings.lockBalances(debited.getId(), credited.getId());
        balanceOf(debited, balances).apply(EntryType.DEBIT, debited.getNormalBalance(), posting.amount());
        balanceOf(credited, balances).apply(EntryType.CREDIT, credited.getNormalBalance(), posting.amount());

        // At commit, a deferred trigger checks the stored entries against the transaction.
        postings.record(
                new LedgerEntry(transaction, debited, EntryType.DEBIT),
                new LedgerEntry(transaction, credited, EntryType.CREDIT));
        events.posted(result);
        return result;
    }

    /** Another transaction committed the same key, reference or reversal first. */
    private PostingResult resolveViolation(Posting posting, DataIntegrityViolationException violation) {
        Optional<PostingResult> committed = findCommitted(posting.identity());
        if (committed.isPresent()) {
            return committed.get();
        }
        if (ConstraintViolations.isViolationOf(violation, UNIQUE_REVERSAL)) {
            throw new LedgerException(ErrorCode.ALREADY_REVERSED,
                    "Transaction " + posting.reversalOf() + " was already reversed.");
        }
        throw violation;
    }

    private static AccountBalance balanceOf(LedgerAccount account, List<AccountBalance> balances) {
        return balances.stream()
                .filter(balance -> balance.getLedgerAccountId().equals(account.getId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Ledger account " + account.getId() + " has no balance"));
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(10, 50L * attempt));
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry a posting", ex);
        }
    }
}
