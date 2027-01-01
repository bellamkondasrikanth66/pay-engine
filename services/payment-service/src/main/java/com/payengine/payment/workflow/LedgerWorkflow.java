package com.payengine.payment.workflow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.payengine.observability.Spans;
import com.payengine.payment.client.CallOutcome;
import com.payengine.payment.client.LedgerClient;
import com.payengine.payment.client.LedgerTransaction;
import com.payengine.payment.client.ServiceResult;
import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.workflow.ServiceCall.OperationType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Brings a payment or refund to an outcome that the ledger has confirmed. The same code
 * runs for the first attempt and for recovery, and continues from the stored status.
 *
 * <p>Every change is a short transaction, and no transaction is open during a call to
 * another service. After a crash at any point, the stored status says what is known: before
 * {@code PROCESSING} nothing was sent, and from then on the ledger must be asked.
 *
 * <p>Each change requires the lease. A worker that lost it stops, and whatever it learned
 * is found again by the current owner.
 */
public abstract class LedgerWorkflow<T extends LedgerOperation> {

    private static final Logger log = LoggerFactory.getLogger(LedgerWorkflow.class);

    private static final String OUTCOME_UNKNOWN = "LEDGER_OUTCOME_UNKNOWN";

    private static final String LEDGER_MISMATCH = "LEDGER_MISMATCH";

    private final JpaRepository<T, UUID> repository;

    private final LedgerClient ledger;

    private final PaymentAttemptRepository attempts;

    private final TransactionTemplate transaction;

    private final Clock clock;

    private final RecoveryProperties recovery;

    private final Spans spans;

    protected LedgerWorkflow(JpaRepository<T, UUID> repository, LedgerClient ledger, WorkflowSupport support) {
        this.repository = repository;
        this.ledger = ledger;
        this.attempts = support.attempts();
        this.transaction = new TransactionTemplate(support.transactionManager());
        this.clock = support.clock();
        this.recovery = support.recovery();
        this.spans = support.spans();
    }

    /** Continues the work as far as possible. The caller must hold the lease. */
    public void run(UUID id, Lease lease) {
        T work = repository.findById(id).orElseThrow();
        try (CorrelationId.Scope scope = CorrelationId.use(work.getCorrelationId())) {
            if (work.getRetryCount() > recovery.maxAttempts()) {
                // Reached only if earlier workers stopped before they could record a result.
                update(work, lease, List.of(), current -> giveUp(current, null));
            }
            else if (work.isSubmitted()) {
                confirm(work, lease);
            }
            else {
                prepare(work, lease).ifPresent(calls -> submit(work, lease, calls));
            }
        }
        catch (LeaseLostException ex) {
            log.atWarn().addKeyValue("reference", work.getReference()).log("Stopped because another worker took over");
        }
    }

    /**
     * Runs before the first ledger request. Returns the calls it made, or nothing if the
     * work must not continue, in which case the reason has already been stored.
     */
    protected Optional<List<ServiceCall<?>>> prepare(T work, Lease lease) {
        return Optional.of(List.of());
    }

    protected abstract OperationType submission();

    /** Must send the same identifiers and values every time it is called for the same work. */
    protected abstract ServiceResult<LedgerTransaction> send(LedgerClient ledger, T work);

    /** Whether the ledger's transaction is the one that this work asked for. */
    protected abstract boolean matches(T work, LedgerTransaction transaction);

    /** Runs in the transaction that stored the new status. */
    protected abstract void statusChanged(T work);

    /** Asks the ledger what became of an earlier request, before considering another one. */
    private void confirm(T work, Lease lease) {
        if (!work.isAwaitingConfirmation()) {
            update(work, lease, List.of(), current -> current.assumeSubmitted(cause(OUTCOME_UNKNOWN,
                    "Processing was interrupted, so the ledger is asked what happened.")));
        }
        ServiceCall<LedgerTransaction> lookup = findEvidence(work);
        switch (lookup.result().outcome()) {
            case SUCCEEDED -> update(work, lease, List.of(lookup),
                    current -> settle(current, lookup.result().value()));
            // The first request may still be running. Sending it again is safe because the
            // ledger posts at most once for this reference and key.
            case NOT_FOUND -> submit(work, lease, List.of(lookup));
            default -> update(work, lease, List.of(lookup), current -> postpone(current, lookup.result()));
        }
    }

    /** Asks the ledger for the transaction that this work requested. Must not run in a transaction. */
    public ServiceCall<LedgerTransaction> findEvidence(T work) {
        return call(OperationType.LEDGER_LOOKUP, () -> ledger.findByReference(work.getLedgerReferenceId()));
    }

    /**
     * Completes work that needs review if the ledger has exactly the transaction it requested.
     * Anything else changes nothing: a transaction that is missing now may still be committed.
     * Runs in the caller's transaction, which must hold the lock on the payment.
     */
    public Evidence applyEvidence(T work, ServiceCall<LedgerTransaction> lookup) {
        record(work, List.of(lookup));
        LedgerTransaction transaction = lookup.result().value();
        return switch (lookup.result().outcome()) {
            case SUCCEEDED -> {
                if (!matches(work, transaction)) {
                    yield Evidence.MISMATCH;
                }
                settle(work, transaction);
                repository.flush();
                statusChanged(work);
                yield Evidence.CONFIRMED;
            }
            case NOT_FOUND -> Evidence.NOT_FOUND;
            default -> Evidence.UNAVAILABLE;
        };
    }

    /** What the ledger proves about work that needs review. */
    public enum Evidence {
        CONFIRMED,
        /** There is a transaction with the right reference, but with other details. */
        MISMATCH,
        /** Nothing is committed so far, which proves nothing about the future. */
        NOT_FOUND,
        UNAVAILABLE
    }

    private void submit(T work, Lease lease, List<ServiceCall<?>> earlierCalls) {
        Instant[] unconfirmedBefore = new Instant[1];
        update(work, lease, earlierCalls, current -> {
            unconfirmedBefore[0] = current.getUnconfirmedSubmissionAt();
            current.startSubmission(cause(null, "The request is being sent to the ledger."));
        });
        ServiceCall<LedgerTransaction> call = call(submission(), () -> send(ledger, work));
        update(work, lease, List.of(call), current -> apply(current, call.result(), unconfirmedBefore[0]));
    }

    private void apply(T work, ServiceResult<LedgerTransaction> result, Instant unconfirmedBefore) {
        switch (result.outcome()) {
            case SUCCEEDED -> settle(work, result.value());
            case CONFLICT -> work.requireReview(cause(result.errorCode(),
                    "The ledger's records contradict this request: " + result.message()));
            case UNKNOWN, NOT_FOUND -> postpone(work, result);
            case UNAVAILABLE -> {
                work.discardLatestSubmission(unconfirmedBefore);
                postpone(work, result);
            }
            case REJECTED, INVALID_REQUEST -> {
                work.discardLatestSubmission(unconfirmedBefore);
                if (unconfirmedBefore != null) {
                    // The refusal is about this request only. An earlier one was never answered
                    // and could still succeed, no matter how long ago it was sent.
                    postpone(work, result);
                }
                else if (result.outcome() == CallOutcome.REJECTED) {
                    reject(work, result);
                }
                else {
                    work.fail(cause("LEDGER_REQUEST_INVALID",
                            "The ledger did not accept the request, so no money moved."));
                }
            }
        }
    }

    private void settle(T work, LedgerTransaction transaction) {
        if (matches(work, transaction)) {
            work.complete(transaction.id(), cause(null, "The ledger confirmed transaction " + transaction.id() + "."));
        }
        else {
            work.requireReview(cause(LEDGER_MISMATCH,
                    "Ledger transaction " + transaction.id() + " has this reference but different details."));
        }
    }

    protected void reject(T work, ServiceResult<?> result) {
        work.reject(cause(result.errorCode(), result.message()));
    }

    /** Tries again later, or gives up if this was the last automatic attempt. */
    protected void postpone(T work, ServiceResult<?> result) {
        if (isLastAttempt(work)) {
            giveUp(work, result);
            return;
        }
        Duration delay = recovery.delayAfter(work.getRetryCount(), ThreadLocalRandom.current().nextDouble());
        Cause cause = cause(result.errorCode(), result.message());
        if (work.getUnconfirmedSubmissionAt() == null) {
            work.scheduleRetry(cause.at().plus(delay), cause);
        }
        else {
            work.awaitConfirmation(cause.at().plus(delay), cause);
        }
    }

    protected boolean isLastAttempt(T work) {
        return work.getRetryCount() >= recovery.maxAttempts();
    }

    /** Only work whose every request certainly had no effect may be called failed. */
    private void giveUp(T work, ServiceResult<?> lastResult) {
        if (work.isSubmitted() && work.getUnconfirmedSubmissionAt() != null) {
            work.requireReview(cause(OUTCOME_UNKNOWN,
                    "Automatic recovery ended without proof of the outcome. The ledger must be checked by hand."));
        }
        else {
            endUnsent(work, lastResult);
        }
    }

    /**
     * Ends work that certainly had no effect on the ledger.
     *
     * @param lastResult the problem of the last attempt, or null if workers kept stopping before
     *     they could record one
     */
    protected void endUnsent(T work, ServiceResult<?> lastResult) {
        work.fail(cause(lastResult == null ? "LEDGER_SERVICE_UNAVAILABLE" : lastResult.errorCode(),
                "The request could not be processed in time, so no money moved."));
    }

    protected Cause cause(String code, String description) {
        return Cause.of(clock.instant().truncatedTo(ChronoUnit.MICROS), code, description);
    }

    protected Clock clock() {
        return clock;
    }

    /** Calls another service. In a trace, this is the step that includes the request. */
    protected <R> ServiceCall<R> call(OperationType operation, Supplier<ServiceResult<R>> request) {
        try (Spans.Scope span = spans.child(operation.spanName())) {
            ServiceCall<R> call = ServiceCall.make(operation, clock, request);
            span.tag("operation", operation).tag("outcome", call.result().outcome());
            return call;
        }
    }

    /** Applies one change, and records the calls that led to it, if the lease is still held. */
    protected void update(T work, Lease lease, List<? extends ServiceCall<?>> calls, Consumer<T> change) {
        Enum<?>[] previous = new Enum<?>[1];
        T updated;
        try {
            updated = transaction.execute(status -> {
                T current = repository.findById(work.getId()).orElseThrow();
                if (!current.isLeasedTo(lease.owner())) {
                    throw new LeaseLostException("The lease belongs to another worker");
                }
                previous[0] = current.getStatus();
                change.accept(current);
                record(current, calls);
                repository.flush();
                if (current.getStatus() != previous[0]) {
                    statusChanged(current);
                }
                return current;
            });
        }
        catch (OptimisticLockingFailureException ex) {
            throw new LeaseLostException("Another worker changed the record first");
        }
        for (ServiceCall<?> call : calls) {
            log.atInfo()
                    .addKeyValue("reference", work.getReference())
                    .addKeyValue("operation", call.operation())
                    .addKeyValue("outcome", call.result().outcome())
                    .addKeyValue("errorCode", call.result().errorCode())
                    .addKeyValue("recoveryAttempt", updated.getRetryCount())
                    .addKeyValue("durationMs", call.durationMs())
                    .log("Downstream operation recorded");
        }
        if (updated.getStatus() != previous[0]) {
            log.atInfo()
                    .addKeyValue("reference", work.getReference())
                    .addKeyValue("previousStatus", previous[0])
                    .addKeyValue("newStatus", updated.getStatus())
                    .addKeyValue("reason", updated.getFailureCode())
                    .log("Status changed");
        }
    }

    private void record(T work, List<? extends ServiceCall<?>> calls) {
        if (calls.isEmpty()) {
            return;
        }
        int number = attempts.countByPaymentId(work.getPaymentId());
        List<PaymentAttempt> finished = new ArrayList<>();
        for (ServiceCall<?> call : calls) {
            finished.add(new PaymentAttempt(work, ++number, call));
        }
        attempts.saveAll(finished);
    }
}
