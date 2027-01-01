package com.payengine.payment.payment;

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
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.Leases;
import com.payengine.workspace.access.DemoLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository payments;

    private final IdempotencyRecordRepository idempotencyRecords;

    private final PaymentWorkflow workflow;

    private final PaymentEvents events;

    private final Leases leases;

    private final TransactionTemplate transaction;

    private final Clock clock;

    private final DemoLimits limits;

    private final DemoPaymentLimits demo;

    private final PaymentMetrics metrics;

    private final Spans spans;

    PaymentService(PaymentRepository payments, IdempotencyRecordRepository idempotencyRecords,
            PaymentWorkflow workflow, PaymentEvents events, Leases leases,
            PlatformTransactionManager transactionManager, Clock clock, DemoLimits limits,
            DemoPaymentLimits demo, PaymentMetrics metrics, Spans spans) {
        this.payments = payments;
        this.idempotencyRecords = idempotencyRecords;
        this.workflow = workflow;
        this.events = events;
        this.leases = leases;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.limits = limits;
        this.demo = demo;
        this.metrics = metrics;
        this.spans = spans;
    }

    /**
     * Stores the payment and the client's key together, and only then contacts other
     * services. If this process stops at any later point, recovery finishes the payment.
     *
     * @param failure null for every payment outside of the Simulation Lab
     */
    SubmittedPayment create(IdempotencyKey key, CreatePaymentRequest request, ControlledFailure failure) {
        try (Spans.Scope span = spans.child("payment.create")) {
            SubmittedPayment submitted = submit(key, request, failure);
            span.tag("payment.status", submitted.payment().status()).tag("replayed", submitted.replayed())
                    .tag("controlled.failure", failure == null ? "NONE" : failure);
            return submitted;
        }
    }

    private SubmittedPayment submit(IdempotencyKey key, CreatePaymentRequest request, ControlledFailure failure) {
        if (failure != null && !ControlledFailure.isAllowed()) {
            throw new PaymentException(ErrorCode.CONTROLLED_FAILURE_NOT_ALLOWED,
                    "Only the Simulation Lab can ask for a controlled failure.");
        }
        Money amount = Money.ofPayment(request.amount());
        Currency currency = Currency.parse(request.currency());
        if (request.sourceAccountId().equals(request.destinationAccountId())) {
            throw new PaymentException(ErrorCode.SAME_ACCOUNT_TRANSFER,
                    "The source and destination accounts must be different.");
        }
        demo.check(amount);
        String fingerprint = RequestFingerprint.of(ClientOperation.PAYMENT, request.sourceAccountId(),
                request.destinationAccountId(), amount.amount(), currency, request.description());

        Optional<UUID> existing = idempotencyRecords.findResource(key, fingerprint);
        if (existing.isPresent()) {
            return repeated(existing.get());
        }
        Lease lease = leases.newLease();
        Payment payment = new Payment(request.sourceAccountId(), request.destinationAccountId(), amount, currency,
                request.description(), failure, lease,
                Cause.of(clock.instant().truncatedTo(ChronoUnit.MICROS), "The payment was requested."), spans.current());
        try {
            transaction.executeWithoutResult(status -> {
                payments.save(payment);
                idempotencyRecords.saveAndFlush(
                        IdempotencyRecord.forPayment(key, fingerprint, payment.getId(), payment.getCreatedAt()));
                events.statusChanged(payment);
                limits.count(DemoPaymentLimits.ACTIVITY, demo.maxPayments(), DemoPaymentLimits.DESCRIPTION);
            });
        }
        catch (DataIntegrityViolationException ex) {
            if (!ConstraintViolations.isViolationOf(ex, IdempotencyRecord.UNIQUE_KEY)) {
                throw ex;
            }
            // An identical request was stored first, and is being processed by its own thread.
            return repeated(idempotencyRecords.findResource(key, fingerprint).orElseThrow());
        }
        log.atInfo().addKeyValue("reference", payment.getReference()).log("Payment created");
        try {
            workflow.run(payment.getId(), lease);
        }
        catch (RuntimeException ex) {
            // The payment exists, so the client must learn about it instead of getting an error.
            log.atError().addKeyValue("reference", payment.getReference()).setCause(ex)
                    .log("Processing was interrupted and will be recovered");
        }
        return new SubmittedPayment(get(payment.getId()), false);
    }

    private SubmittedPayment repeated(UUID id) {
        metrics.replayed(ClientOperation.PAYMENT);
        return new SubmittedPayment(get(id), true);
    }

    @Transactional(readOnly = true)
    public PaymentResponse get(UUID id) {
        return PaymentResponse.from(find(id));
    }

    @Transactional(readOnly = true)
    public List<PaymentHistoryEntry> getHistory(UUID id) {
        find(id);
        return payments.findHistory(id).stream().map(PaymentHistoryEntry::from).toList();
    }

    @Transactional(readOnly = true)
    public PaymentPageResponse search(PaymentSearchRequest request) {
        return PaymentPageResponse.from(payments.findAll(request.toSpecification(), request.toPageable()));
    }

    private Payment find(UUID id) {
        return payments.findById(id).orElseThrow(() -> new PaymentException(ErrorCode.PAYMENT_NOT_FOUND,
                "Payment " + id + " was not found."));
    }
}
