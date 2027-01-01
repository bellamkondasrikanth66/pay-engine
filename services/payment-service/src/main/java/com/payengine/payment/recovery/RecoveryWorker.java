package com.payengine.payment.recovery;

import com.payengine.observability.Spans;
import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.metrics.PaymentMetrics;
import com.payengine.payment.payment.PaymentWorkflow;
import com.payengine.payment.refund.RefundWorkflow;
import com.payengine.payment.workflow.Leases;
import com.payengine.payment.workflow.Leases.WorkType;
import com.payengine.payment.workflow.LedgerWorkflow;
import com.payengine.payment.workflow.RecoveryProperties;
import com.payengine.workspace.WorkspaceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Finishes payments and refunds that are due for a retry or were abandoned. Several
 * instances can run at once, because each piece of work is leased to one of them.
 */
@Component
public class RecoveryWorker {

    private static final Logger log = LoggerFactory.getLogger(RecoveryWorker.class);

    private final Leases leases;

    private final PaymentWorkflow payments;

    private final RefundWorkflow refunds;

    private final int batchSize;

    private final PaymentMetrics metrics;

    private final Spans spans;

    RecoveryWorker(Leases leases, PaymentWorkflow payments, RefundWorkflow refunds, RecoveryProperties recovery,
            PaymentMetrics metrics, Spans spans) {
        this.leases = leases;
        this.payments = payments;
        this.refunds = refunds;
        this.batchSize = recovery.batchSize();
        this.metrics = metrics;
        this.spans = spans;
    }

    /** Returns how many payments and refunds were taken up. */
    public int recoverDueWork() {
        int taken = 0;
        while (taken < batchSize) {
            // One of each, so that neither kind can keep the other waiting.
            boolean payment = recoverNext(WorkType.PAYMENT, payments);
            boolean refund = recoverNext(WorkType.REFUND, refunds);
            taken += (payment ? 1 : 0) + (refund ? 1 : 0);
            if (!payment && !refund) {
                break;
            }
        }
        return taken;
    }

    /** Claims one at a time, so that a lease never runs out while its work waits in a queue. */
    private boolean recoverNext(WorkType type, LedgerWorkflow<?> workflow) {
        return leases.claimNext(type).map(work -> {
            metrics.recoveryStarted(type);
            String name = type == WorkType.PAYMENT ? "payment.recover" : "refund.recover";
            try (WorkspaceContext.Scope workspace = WorkspaceContext.use(work.workspaceId());
                    CorrelationId.Scope correlation = CorrelationId.use(work.correlationId());
                    Spans.Scope span = spans.later(name, work.cause())) {
                try {
                    workflow.run(work.id(), work.lease());
                }
                catch (RuntimeException ex) {
                    span.failed(ex);
                    // The lease expires, and then the work is due again.
                    log.atError().addKeyValue("workType", type).addKeyValue("id", work.id()).setCause(ex)
                            .log("Recovery was interrupted");
                }
            }
            return true;
        }).orElse(false);
    }
}
