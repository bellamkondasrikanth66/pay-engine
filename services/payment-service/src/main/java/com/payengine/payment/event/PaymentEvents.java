package com.payengine.payment.event;

import java.time.Duration;
import java.util.UUID;

import com.payengine.outbox.NewEvent;
import com.payengine.outbox.Outbox;
import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.metrics.PaymentMetrics;
import com.payengine.payment.payment.ControlledFailure;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.refund.Refund;
import com.payengine.payment.workflow.LedgerOperation;

import org.springframework.stereotype.Component;

/**
 * Turns committed status changes into events and measurements. Call it in the transaction of the change, after
 * the change was flushed. Every such change also updates the payment's version, so two events
 * of one payment can never be stored at the same time.
 */
@Component
public class PaymentEvents {

    public static final String TOPIC = "payengine.payment.events.v1";

    private static final int SCHEMA_VERSION = 2;

    private final Outbox outbox;

    private final PaymentMetrics metrics;

    PaymentEvents(Outbox outbox, PaymentMetrics metrics) {
        this.outbox = outbox;
        this.metrics = metrics;
    }

    public void statusChanged(Payment payment) {
        metrics.statusChanged(payment);
        PaymentEventType.of(payment.getStatus()).ifPresent(type -> append(type, payment, payment, null));
    }

    /** Follows up on {@code PAYMENT_FRAUD_REVIEW}. Whether money moves is only known later. */
    public void reviewApproved(Payment payment) {
        append(PaymentEventType.PAYMENT_REVIEW_APPROVED, payment, payment, null);
    }

    /** Call this before {@link #statusChanged(Payment)}, which reports the rejection itself. */
    public void reviewRejected(Payment payment) {
        append(PaymentEventType.PAYMENT_REVIEW_REJECTED, payment, payment, null);
    }

    /** Refund events belong to the payment's sequence, so consumers get them in order. */
    public void statusChanged(Refund refund) {
        metrics.statusChanged(refund);
        PaymentEventType.of(refund.getStatus()).ifPresent(type -> append(type, refund.getPayment(), refund, refund));
    }

    private void append(PaymentEventType type, Payment payment, LedgerOperation changed, Refund refund) {
        UUID transaction = refund == null ? payment.getLedgerTransactionId() : refund.getLedgerReversalId();
        boolean late = type == PaymentEventType.PAYMENT_COMPLETED
                && payment.meets(ControlledFailure.NOTIFICATION_DELAYED);
        outbox.append(new NewEvent(TOPIC, "PAYMENT", payment.getId(), type.name(), SCHEMA_VERSION,
                CorrelationId.current(), changed.getUpdatedAt(), new PaymentEventPayload(
                        payment.getId(),
                        payment.getReference(),
                        refund == null ? null : refund.getId(),
                        refund == null ? null : refund.getReference(),
                        payment.getSourceAccountId(),
                        payment.getDestinationAccountId(),
                        changed.getAmount().amount().toPlainString(),
                        changed.getCurrency().name(),
                        changed.getFailureCode(),
                        changed.getLedgerReferenceId(),
                        transaction)), late ? ControlledFailure.DELAY : Duration.ZERO);
    }
}
