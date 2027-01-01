package com.payengine.payment.refund;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.observability.Spans;
import com.payengine.payment.event.PaymentEvents;
import com.payengine.payment.exception.ConstraintViolations;
import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;
import com.payengine.payment.idempotency.ClientOperation;
import com.payengine.payment.idempotency.IdempotencyKey;
import com.payengine.payment.idempotency.IdempotencyRecord;
import com.payengine.payment.idempotency.IdempotencyRecordRepository;
import com.payengine.payment.idempotency.RequestFingerprint;
import com.payengine.payment.metrics.PaymentMetrics;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentRepository;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.Leases;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final RefundRepository refunds;

    private final PaymentRepository payments;

    private final IdempotencyRecordRepository idempotencyRecords;

    private final RefundWorkflow workflow;

    private final PaymentEvents events;

    private final Leases leases;

    private final TransactionTemplate transaction;

    private final Clock clock;

    private final PaymentMetrics metrics;

    private final Spans spans;

    RefundService(RefundRepository refunds, PaymentRepository payments,
            IdempotencyRecordRepository idempotencyRecords, RefundWorkflow workflow, PaymentEvents events,
            Leases leases, PlatformTransactionManager transactionManager, Clock clock, PaymentMetrics metrics,
            Spans spans) {
        this.refunds = refunds;
        this.payments = payments;
        this.idempotencyRecords = idempotencyRecords;
        this.workflow = workflow;
        this.events = events;
        this.leases = leases;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.metrics = metrics;
        this.spans = spans;
    }

    SubmittedRefund create(UUID paymentId, IdempotencyKey key, CreateRefundRequest request) {
        try (Spans.Scope span = spans.child("refund.execute")) {
            SubmittedRefund submitted = submit(paymentId, key, request);
            span.tag("refund.status", submitted.refund().status()).tag("replayed", submitted.replayed());
            return submitted;
        }
    }

    private SubmittedRefund submit(UUID paymentId, IdempotencyKey key, CreateRefundRequest request) {
        String fingerprint = RequestFingerprint.of(ClientOperation.REFUND, paymentId, request.reason());
        Lease lease = leases.newLease();
        StoredRefund stored;
        try {
            stored = transaction.execute(status -> store(paymentId, key, fingerprint, request, lease));
        }
        catch (DataIntegrityViolationException ex) {
            if (!ConstraintViolations.isViolationOf(ex, IdempotencyRecord.UNIQUE_KEY)) {
                throw ex;
            }
            // The key was used for another payment at the same moment, which this reports.
            stored = new StoredRefund(idempotencyRecords.findResource(key, fingerprint).orElseThrow(), true);
        }
        if (!stored.replayed()) {
            try {
                workflow.run(stored.id(), lease);
            }
            catch (RuntimeException ex) {
                // The refund exists, so the client must learn about it instead of getting an error.
                log.atError().addKeyValue("refundId", stored.id()).setCause(ex)
                        .log("Processing was interrupted and will be recovered");
            }
        }
        else {
            metrics.replayed(ClientOperation.REFUND);
        }
        return new SubmittedRefund(get(stored.id()), stored.replayed());
    }

    /** The lock makes identical requests take turns, so the later one finds the earlier one's key. */
    private StoredRefund store(UUID paymentId, IdempotencyKey key, String fingerprint, CreateRefundRequest request,
            Lease lease) {
        Payment payment = payments.findAndLock(paymentId).orElseThrow(() -> paymentNotFound(paymentId));
        Optional<UUID> existing = idempotencyRecords.findResource(key, fingerprint);
        if (existing.isPresent()) {
            return new StoredRefund(existing.get(), true);
        }
        requireRefundable(payment);
        Refund refund = refunds.save(new Refund(payment, request.reason(), lease,
                Cause.of(clock.instant().truncatedTo(ChronoUnit.MICROS), "A refund was requested."), spans.current()));
        idempotencyRecords.saveAndFlush(
                IdempotencyRecord.forRefund(key, fingerprint, refund.getId(), refund.getCreatedAt()));
        events.statusChanged(refund);
        log.atInfo()
                .addKeyValue("reference", refund.getReference())
                .addKeyValue("paymentReference", payment.getReference())
                .log("Refund created");
        return new StoredRefund(refund.getId(), false);
    }

    private static void requireRefundable(Payment payment) {
        switch (payment.getStatus()) {
            case COMPLETED -> { }
            case REFUND_PENDING -> throw new PaymentException(ErrorCode.REFUND_IN_PROGRESS,
                    "A refund of this payment is already being processed.");
            case REFUNDED -> throw new PaymentException(ErrorCode.ALREADY_REFUNDED,
                    "This payment was already refunded.");
            case REJECTED, FAILED -> throw new PaymentException(ErrorCode.REFUND_NOT_ALLOWED,
                    "No money moved for this payment, so there is nothing to refund.");
            case INITIATED, VALIDATING, PROCESSING, RETRY_SCHEDULED, PENDING_CONFIRMATION, MANUAL_REVIEW,
                    FRAUD_REVIEW ->
                    throw new PaymentException(ErrorCode.INVALID_PAYMENT_STATE,
                            "The outcome of this payment is not settled, so it cannot be refunded now.");
        }
    }

    @Transactional(readOnly = true)
    public RefundResponse get(UUID id) {
        return refunds.findById(id).map(RefundResponse::from)
                .orElseThrow(() -> new PaymentException(ErrorCode.REFUND_NOT_FOUND,
                        "Refund " + id + " was not found."));
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> getByPayment(UUID paymentId) {
        if (!payments.existsById(paymentId)) {
            throw paymentNotFound(paymentId);
        }
        return refunds.findByPayment(paymentId).stream().map(RefundResponse::from).toList();
    }

    private static PaymentException paymentNotFound(UUID paymentId) {
        return new PaymentException(ErrorCode.PAYMENT_NOT_FOUND, "Payment " + paymentId + " was not found.");
    }

    private record StoredRefund(UUID id, boolean replayed) {
    }

    /** The current state of the refund that a request asked for, and whether it already existed. */
    record SubmittedRefund(RefundResponse refund, boolean replayed) {
    }
}
