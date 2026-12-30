package com.payengine.payment.review;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.client.LedgerTransaction;
import com.payengine.payment.event.PaymentEvents;
import com.payengine.payment.exception.ConstraintViolations;
import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentApproval;
import com.payengine.payment.payment.PaymentRepository;
import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.payment.PaymentWorkflow;
import com.payengine.payment.refund.Refund;
import com.payengine.payment.refund.RefundRepository;
import com.payengine.payment.refund.RefundWorkflow;
import com.payengine.payment.review.OperatorAction.Result;
import com.payengine.payment.review.ReviewDetailsResponse.Approval;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.Leases;
import com.payengine.payment.workflow.LedgerOperation;
import com.payengine.payment.workflow.LedgerWorkflow;
import com.payengine.payment.workflow.LedgerWorkflow.Evidence;
import com.payengine.payment.workflow.ServiceCall;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Carries out what operators decide. Every action locks the payment, so two operators take
 * turns and the second one sees what the first one did. The action is recorded in the same
 * transaction as its effect, and refused actions are recorded as well.
 *
 * <p>No action moves money itself. An approved payment continues in the normal workflow, and
 * an open outcome is only settled by what the ledger has recorded.
 */
@Service
class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

    private final PaymentRepository payments;

    private final RefundRepository refunds;

    private final OperatorActionRepository actions;

    private final PaymentApprovalRepository approvals;

    private final PaymentWorkflow paymentWorkflow;

    private final RefundWorkflow refundWorkflow;

    private final PaymentEvents events;

    private final Leases leases;

    private final ReviewProperties properties;

    private final MeterRegistry metrics;

    private final TransactionTemplate transaction;

    private final Clock clock;

    ReviewService(PaymentRepository payments, RefundRepository refunds, OperatorActionRepository actions,
            PaymentApprovalRepository approvals, PaymentWorkflow paymentWorkflow, RefundWorkflow refundWorkflow,
            PaymentEvents events, Leases leases, ReviewProperties properties, MeterRegistry metrics,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.actions = actions;
        this.approvals = approvals;
        this.paymentWorkflow = paymentWorkflow;
        this.refundWorkflow = refundWorkflow;
        this.events = events;
        this.leases = leases;
        this.properties = properties;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    RecordedAction approve(ReviewCommand command) {
        Lease lease = leases.newLease();
        RecordedAction recorded = record(command, payment -> {
            ErrorCode refusal = whyNotApprovable(payment);
            if (refusal != null) {
                return Result.refused(refusal);
            }
            Instant now = now();
            PaymentApproval approval = approvals.save(new PaymentApproval(command.actionId(), payment,
                    command.operator(), now, properties.approvalValidity()));
            payment.approve(approval, lease, Cause.of(now, "REVIEW_APPROVED",
                    "The payment was approved after a review and is being processed."));
            payments.flush();
            events.reviewApproved(payment);
            return Result.accepted();
        });
        return resume(recorded, command, lease);
    }

    RecordedAction reject(ReviewCommand command) {
        return requireAllowed(record(command, payment -> {
            if (payment.getStatus() != PaymentStatus.FRAUD_REVIEW) {
                return Result.refused(ErrorCode.REVIEW_NOT_PENDING);
            }
            payment.decline(Cause.of(now(), ErrorCode.REVIEW_REJECTED.name(),
                    "The payment was declined after a review. No money was moved."));
            payments.flush();
            events.reviewRejected(payment);
            events.statusChanged(payment);
            return Result.accepted();
        }));
    }

    RecordedAction retryAssessment(ReviewCommand command) {
        Lease lease = leases.newLease();
        RecordedAction recorded = record(command, payment -> {
            if (payment.getStatus() != PaymentStatus.FRAUD_REVIEW) {
                return Result.refused(ErrorCode.REVIEW_NOT_PENDING);
            }
            if (payment.getFraudAssessment() != null) {
                return Result.refused(ErrorCode.ASSESSMENT_EXISTS);
            }
            payment.resumeScreening(lease, Cause.of(now(), "SCREENING_REPEATED", "The payment is checked again."));
            payments.flush();
            return Result.accepted();
        });
        return resume(recorded, command, lease);
    }

    RecordedAction recheckPayment(ReviewCommand command) {
        return recheck(command, ReviewCategory.PAYMENT_OUTCOME, paymentWorkflow,
                () -> payments.findById(command.paymentId()).orElseThrow());
    }

    RecordedAction recheckRefund(ReviewCommand command) {
        return recheck(command, ReviewCategory.REFUND_OUTCOME, refundWorkflow,
                () -> refunds.findById(command.refundId()).orElseThrow());
    }

    /**
     * Asks the ledger between two transactions, and checks the state again in the second one.
     * Only the ledger's matching transaction settles anything.
     */
    private <T extends LedgerOperation> RecordedAction recheck(ReviewCommand command, ReviewCategory category,
            LedgerWorkflow<T> workflow, Supplier<T> work) {
        Function<Payment, Result> check = payment -> isUnderReview(command, payment, category) ? null
                : Result.refused(ErrorCode.REVIEW_NOT_PENDING);
        RecordedAction settled = record(command, check);
        if (settled != null) {
            return requireAllowed(settled);
        }
        ServiceCall<LedgerTransaction> lookup = workflow.findEvidence(work.get());
        return requireAllowed(record(command, payment -> {
            Result refusal = check.apply(payment);
            if (refusal != null) {
                return refusal;
            }
            Evidence evidence = workflow.applyEvidence(work.get(), lookup);
            LedgerTransaction transaction = lookup.result().value();
            return new Result(ActionOutcome.valueOf(evidence.name()), null,
                    transaction == null ? null : transaction.id());
        }));
    }

    private boolean isUnderReview(ReviewCommand command, Payment payment, ReviewCategory category) {
        return ReviewCategory.of(payment) == category && (command.refundId() == null
                || refunds.findUnderReview(List.of(payment.getId())).stream()
                        .anyMatch(refund -> refund.getId().equals(command.refundId())));
    }

    private static ErrorCode whyNotApprovable(Payment payment) {
        if (payment.getFraudAssessment() != null && payment.getFraudAssessment().decision() == FraudDecision.BLOCK) {
            return ErrorCode.APPROVAL_NOT_ALLOWED;
        }
        if (payment.getStatus() != PaymentStatus.FRAUD_REVIEW) {
            return ErrorCode.REVIEW_NOT_PENDING;
        }
        return payment.getFraudAssessment() == null ? ErrorCode.ASSESSMENT_REQUIRED : null;
    }

    /**
     * Runs one action at most once for its ID.
     *
     * @param action changes the payment and returns the result, or null to record nothing yet
     */
    private RecordedAction record(ReviewCommand command, Function<Payment, Result> action) {
        RecordedAction recorded;
        try {
            recorded = transaction.execute(status -> {
                Payment payment = payments.findAndLock(command.paymentId()).orElseThrow(
                        () -> paymentNotFound(command.paymentId()));
                Optional<OperatorAction> earlier = actions.findById(command.actionId());
                if (earlier.isPresent()) {
                    return new RecordedAction(earlier.filter(stored -> stored.isFor(command))
                            .orElseThrow(ReviewService::actionIdReused), payment.getReference(), true);
                }
                PaymentStatus previousStatus = payment.getStatus();
                Result result = action.apply(payment);
                return result == null ? null : new RecordedAction(actions.saveAndFlush(
                        new OperatorAction(command, payment, previousStatus, result, now())),
                        payment.getReference(), false);
            });
        }
        catch (DataIntegrityViolationException ex) {
            // The same ID was used for another payment at the same moment.
            throw ConstraintViolations.isViolationOf(ex, OperatorAction.PRIMARY_KEY) ? actionIdReused() : ex;
        }
        if (recorded != null && !recorded.replayed()) {
            OperatorAction stored = recorded.action();
            metrics.counter("payengine.operator.actions", "type", stored.getActionType().name(), "outcome",
                    stored.getOutcome().name()).increment();
            log.atInfo().addKeyValue("actionId", stored.getActionId()).addKeyValue("operator", stored.getOperator())
                    .addKeyValue("type", stored.getActionType()).addKeyValue("outcome", stored.getOutcome())
                    .addKeyValue("refusalCode", stored.getRefusalCode())
                    .addKeyValue("reference", recorded.paymentReference())
                    .log("Operator action recorded");
        }
        return recorded;
    }

    /** Continues in the normal workflow. If this process stops here, recovery takes over. */
    private RecordedAction resume(RecordedAction recorded, ReviewCommand command, Lease lease) {
        requireAllowed(recorded);
        if (!recorded.replayed()) {
            try {
                paymentWorkflow.run(command.paymentId(), lease);
            }
            catch (RuntimeException ex) {
                // The action is recorded, so the operator must learn about it instead of getting an error.
                log.atError().addKeyValue("reference", recorded.paymentReference()).setCause(ex)
                        .log("Processing was interrupted and will be recovered");
            }
        }
        return recorded;
    }

    /** Reports a refusal only after it was recorded. */
    private static RecordedAction requireAllowed(RecordedAction recorded) {
        ErrorCode refusal = recorded.action().getRefusalCode();
        if (refusal == null) {
            return recorded;
        }
        throw new PaymentException(refusal, switch (refusal) {
            case APPROVAL_NOT_ALLOWED -> "The fraud service blocked this payment. That cannot be overruled.";
            case ASSESSMENT_REQUIRED -> "The payment has not been assessed for fraud yet. Repeat the assessment first.";
            case ASSESSMENT_EXISTS -> "The payment already has an assessment, which is final.";
            default -> "This does not wait for such an action, or no longer does.";
        });
    }

    UUID findPaymentOfRefund(UUID refundId) {
        return refunds.findPaymentId(refundId).orElseThrow(() -> new PaymentException(ErrorCode.REFUND_NOT_FOUND,
                "Refund " + refundId + " was not found."));
    }

    @Transactional(readOnly = true)
    public ReviewResponse get(UUID paymentId) {
        Payment payment = payments.findById(paymentId).orElseThrow(() -> paymentNotFound(paymentId));
        return ReviewResponse.from(payment, findRefunds(List.of(payment)).get(paymentId));
    }

    @Transactional(readOnly = true)
    public ReviewDetailsResponse getDetails(UUID paymentId) {
        return new ReviewDetailsResponse(get(paymentId),
                actions.findByPaymentIdOrderByRecordedOrder(paymentId).stream()
                        .map(OperatorActionResponse::from).toList(),
                approvals.findByPaymentIdOrderByApprovedAt(paymentId).stream().map(Approval::from).toList());
    }

    @Transactional(readOnly = true)
    public ReviewPageResponse search(ReviewSearchRequest request) {
        Page<Payment> page = payments.findAll(request.toSpecification(), request.toPageable());
        Map<UUID, Refund> refundsUnderReview = findRefunds(page.getContent());
        return new ReviewPageResponse(
                page.map(payment -> ReviewResponse.from(payment, refundsUnderReview.get(payment.getId()))).getContent(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private Map<UUID, Refund> findRefunds(List<Payment> found) {
        return refunds.findUnderReview(found.stream().map(Payment::getId).toList()).stream()
                .collect(Collectors.toMap(Refund::getPaymentId, Function.identity()));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static PaymentException paymentNotFound(UUID paymentId) {
        return new PaymentException(ErrorCode.PAYMENT_NOT_FOUND, "Payment " + paymentId + " was not found.");
    }

    private static PaymentException actionIdReused() {
        return new PaymentException(ErrorCode.OPERATOR_ACTION_CONFLICT,
                "This action ID was already used for a different request.");
    }

    /** @param replayed whether an identical request had already been carried out */
    record RecordedAction(OperatorAction action, String paymentReference, boolean replayed) {
    }
}
