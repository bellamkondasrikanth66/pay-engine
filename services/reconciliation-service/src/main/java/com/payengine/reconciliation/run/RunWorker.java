package com.payengine.reconciliation.run;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.payengine.observability.Spans;
import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.VerificationQueue;
import com.payengine.reconciliation.run.RunStore.OpenFinding;
import com.payengine.reconciliation.run.RunStore.ScannedRecord;
import com.payengine.reconciliation.source.LedgerServiceClient;
import com.payengine.reconciliation.source.PaymentServiceClient;
import com.payengine.reconciliation.source.PaymentServiceClient.Order;
import com.payengine.reconciliation.source.SourceUnavailableException;
import com.payengine.reconciliation.verification.Judgement;
import com.payengine.reconciliation.verification.Outcome;
import com.payengine.reconciliation.verification.Verifier;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Carries out runs page by page. Each page is a request to another service followed by a
 * short transaction that stores the records and the progress together. Nothing but the
 * current page is in memory.
 */
@Component
class RunWorker {

    private static final Logger log = LoggerFactory.getLogger(RunWorker.class);

    private static final String UNEXPECTED = "UNEXPECTED_ERROR";

    private final RunStore store;

    private final PaymentServiceClient paymentService;

    private final LedgerServiceClient ledgerService;

    private final Verifier verifier;

    private final VerificationQueue queue;

    private final RunProperties properties;

    private final MeterRegistry metrics;

    private final Spans spans;

    RunWorker(RunStore store, PaymentServiceClient paymentService, LedgerServiceClient ledgerService,
            Verifier verifier, VerificationQueue queue, RunProperties properties, MeterRegistry metrics,
            Spans spans) {
        this.store = store;
        this.paymentService = paymentService;
        this.ledgerService = ledgerService;
        this.verifier = verifier;
        this.queue = queue;
        this.properties = properties;
        this.metrics = metrics;
        this.spans = spans;
    }

    /** Starts or continues one run that no other worker has. */
    void work() {
        Optional<ReconciliationRun> claimed = store.claim();
        if (claimed.isPresent()) {
            try (CorrelationId.Scope scope = CorrelationId.use(claimed.get().correlationId());
                    WorkspaceContext.Scope workspace = WorkspaceContext.use(claimed.get().workspaceId());
                    Spans.Scope span = spans.root("reconciliation.run")) {
                span.tag("type", claimed.get().type());
                execute(claimed.get());
            }
        }
    }

    private void execute(ReconciliationRun claimed) {
        ReconciliationRun run = claimed;
        try {
            if (run.failedAttempts() >= properties.maxAttempts()) {
                finished(store.giveUp(run, RunStatus.FAILED, "WORKER_STOPPED",
                        "The worker stopped again and again at the same point."));
                return;
            }
            log.atInfo().addKeyValue("runId", run.id()).addKeyValue("type", run.type())
                    .addKeyValue("phase", run.phase()).log("Reconciliation run started or continued");
            while (run.phase() != RunPhase.DONE) {
                run = step(run);
            }
            finished(store.complete(run));
        }
        catch (LeaseLostException ex) {
            log.atWarn().addKeyValue("runId", run.id()).log("Another worker has taken over the reconciliation run");
        }
        catch (SourceUnavailableException ex) {
            stop(run, RunStatus.PARTIAL, ex.service() + "_UNAVAILABLE",
                    "The service did not give a usable answer during " + run.phase() + ".", ex);
        }
        catch (RuntimeException ex) {
            stop(run, RunStatus.FAILED, UNEXPECTED, "An unexpected error occurred during " + run.phase() + ".", ex);
        }
    }

    /** @param last the status if this was the last attempt */
    private void stop(ReconciliationRun run, RunStatus last, String errorCode, String detail, RuntimeException cause) {
        log.atWarn().addKeyValue("runId", run.id()).addKeyValue("phase", run.phase())
                .addKeyValue("errorCode", errorCode).addKeyValue("failedAttempts", run.failedAttempts() + 1)
                .setCause(errorCode.equals(UNEXPECTED) ? cause : null).log("Reconciliation run stopped");
        try {
            if (run.failedAttempts() + 1 < properties.maxAttempts()) {
                store.interrupt(run, errorCode, detail);
            }
            else {
                finished(store.giveUp(run, last, errorCode, detail));
            }
        }
        catch (LeaseLostException ex) {
            log.atWarn().addKeyValue("runId", run.id()).log("Another worker has taken over the reconciliation run");
        }
    }

    private ReconciliationRun step(ReconciliationRun run) {
        return switch (run.phase()) {
            case PAYMENT_SCAN -> scanPayments(run);
            case LEDGER_SCAN -> scanLedger(run);
            case PAYMENT_CHECK, LEDGER_CHECK -> checkRecords(run);
            case INTEGRITY_CHECK -> {
                verifier.verify(Subject.LEDGER);
                yield store.advance(run, null, Map.of());
            }
            case FINDING_RECHECK -> recheckFindings(run);
            case DONE -> run;
        };
    }

    /**
     * The creation time never changes, so it covers every payment exactly once even if many
     * change during the scan. An incremental run looks for changes instead.
     */
    private ReconciliationRun scanPayments(ReconciliationRun run) {
        PaymentServiceClient.Page page = paymentService.scan(
                run.type() == RunType.FULL ? Order.CREATED : Order.UPDATED,
                run.scanFrom(), run.cutoff(), run.cursor(), properties.pageSize());
        return store.savePayments(run, page.payments().stream()
                .sorted(Comparator.comparing(PaymentSnapshot::id)).toList(), page.nextCursor());
    }

    private ReconciliationRun scanLedger(ReconciliationRun run) {
        LedgerServiceClient.Page page = ledgerService.scan(run.scanFrom(), run.cutoff(), run.cursor(),
                properties.pageSize());
        return store.saveTransactions(run, page.transactions().stream()
                .sorted(Comparator.comparing(LedgerSnapshot::id)).toList(), page.nextCursor());
    }

    private ReconciliationRun checkRecords(ReconciliationRun run) {
        boolean payments = run.phase() == RunPhase.PAYMENT_CHECK;
        List<ScannedRecord> records = store.nextRecords(run);
        List<Outcome> outcomes = new ArrayList<>();
        for (ScannedRecord record : records) {
            Subject subject = payments ? Subject.payment(record.id()) : Subject.transaction(record.id());
            // The local copy of a record that its service did not return proves nothing.
            Judgement judgement = record.returned() ? verifier.checkScanned(subject) : verifier.verify(subject);
            if (judgement.recheckAt() != null) {
                queue.add(judgement.subject(), judgement.recheckAt());
            }
            outcomes.add(judgement.outcome());
            store.renewLease(run);
        }
        ReconciliationRun progress = store.countOutcomes(run,
                records.size() < properties.pageSize() ? null : records.getLast().id().toString(), outcomes);
        metrics.counter("payengine.reconciliation.records.examined", "source", payments ? "PAYMENT" : "LEDGER")
                .increment(records.size());
        metrics.counter("payengine.reconciliation.records.inconclusive")
                .increment(outcomes.stream().filter(Outcome.INCONCLUSIVE::equals).count());
        return progress;
    }

    private ReconciliationRun recheckFindings(ReconciliationRun run) {
        List<OpenFinding> findings = store.nextOpenFindings(run);
        for (Subject subject : findings.stream().map(OpenFinding::subject).distinct().toList()) {
            verifier.verify(subject);
            store.renewLease(run);
        }
        return store.advance(run, findings.size() < properties.pageSize() ? null
                : findings.getLast().id().toString(), "findings_rechecked", findings.size());
    }

    private void finished(ReconciliationRun run) {
        Timer.builder("payengine.reconciliation.runs").description("Finished runs, from their first start to the end")
                .tag("type", run.type().name()).tag("status", run.status().name())
                .tag("result", run.result() == null ? "NONE" : run.result().name()).register(metrics)
                .record(Duration.between(run.startedAt(), run.finishedAt()));
        log.atInfo().addKeyValue("runId", run.id()).addKeyValue("status", run.status())
                .addKeyValue("result", run.result())
                .addKeyValue("examined", run.paymentsExamined() + run.transactionsExamined())
                .addKeyValue("notExamined", run.notExamined()).addKeyValue("openFindings", run.openFindings())
                .log("Reconciliation run finished");
    }
}
