package com.payengine.payment.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.payment.client.AccountClient;
import com.payengine.payment.client.AssessmentCommand;
import com.payengine.payment.client.CallOutcome;
import com.payengine.payment.client.ExternalAccount;
import com.payengine.payment.client.ExternalAssessment;
import com.payengine.payment.client.FraudClient;
import com.payengine.payment.client.LedgerClient;
import com.payengine.payment.client.LedgerTransaction;
import com.payengine.payment.client.ServiceResult;
import com.payengine.payment.client.TransferCommand;
import com.payengine.payment.event.PaymentEvents;
import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.LedgerWorkflow;
import com.payengine.payment.workflow.ServiceCall;
import com.payengine.payment.workflow.ServiceCall.OperationType;
import com.payengine.payment.workflow.WorkflowSupport;

import org.springframework.stereotype.Component;

/** Checks the accounts, has the payment screened for fraud, and has the ledger transfer the money. */
@Component
public class PaymentWorkflow extends LedgerWorkflow<Payment> {

    private static final String NOT_SCREENED_IN_TIME =
            "The payment could not be screened in time and is held for review. No money was moved.";

    private final AccountClient accounts;

    private final FraudClient fraud;

    private final PaymentEvents events;

    PaymentWorkflow(PaymentRepository payments, AccountClient accounts, FraudClient fraud,
            LedgerClient ledger, PaymentEvents events, WorkflowSupport support) {
        super(payments, ledger, support);
        this.accounts = accounts;
        this.fraud = fraud;
        this.events = events;
    }

    /**
     * Runs again on every retry, because an account may have been frozen in the meantime. An
     * approval is kept, so a payment that waits for the ledger is not screened twice. One that
     * an operator gave is only kept for a limited time.
     */
    @Override
    protected Optional<List<ServiceCall<?>>> prepare(Payment payment, Lease lease) {
        if (payment.getStatus() != PaymentStatus.VALIDATING) {
            update(payment, lease, List.of(),
                    current -> current.startValidation(cause(null, "The accounts are being checked.")));
        }
        ServiceCall<ExternalAccount> check = ServiceCall.make(OperationType.ACCOUNT_VALIDATION, clock(),
                () -> checkAccounts(payment));
        ServiceResult<ExternalAccount> result = check.result();
        if (result.succeeded() && payment.hasExpiredApproval(clock().instant())) {
            update(payment, lease, List.of(check), current -> current.holdForFraudReview(cause(
                    "REVIEW_APPROVAL_EXPIRED", "The payment could not be sent in time after its review and is held "
                            + "for another one. No money was moved.")));
            return Optional.empty();
        }
        if (result.succeeded()) {
            return payment.isApproved() ? Optional.of(List.of(check)) : screen(payment, lease, check);
        }
        update(payment, lease, List.of(check), current -> {
            if (result.outcome() == CallOutcome.REJECTED) {
                reject(current, result);
            }
            else {
                postpone(current, result);
            }
        });
        return Optional.empty();
    }

    /** Continues only with an approval. Without an answer the payment waits: it is never sent unscreened. */
    private Optional<List<ServiceCall<?>>> screen(Payment payment, Lease lease, ServiceCall<?> accountCheck) {
        ServiceCall<ExternalAssessment> screening = ServiceCall.make(OperationType.FRAUD_ASSESSMENT, clock(),
                () -> fraud.assess(new AssessmentCommand(payment.getId(), payment.getSourceAccountId(),
                        payment.getDestinationAccountId(), payment.getAmount().amount(),
                        payment.getCurrency().name())));
        ServiceResult<ExternalAssessment> result = screening.result();
        boolean[] approved = new boolean[1];
        update(payment, lease, List.of(accountCheck, screening), current -> {
            if (result.succeeded()) {
                applyDecision(current, FraudAssessment.of(result.value()));
            }
            else {
                handleMissingAssessment(current, result);
            }
            approved[0] = current.isApproved();
        });
        return approved[0] ? Optional.of(List.of()) : Optional.empty();
    }

    /** The assessment and its consequence are stored in one transaction. */
    private void applyDecision(Payment payment, FraudAssessment assessment) {
        payment.recordFraudAssessment(assessment);
        switch (assessment.decision()) {
            case ALLOW -> { }
            // The texts reach the customer, so they say nothing about the rules.
            case REVIEW -> payment.holdForFraudReview(cause("FRAUD_REVIEW_REQUIRED",
                    "The payment is held for review. No money was moved."));
            case BLOCK -> reject(payment, ServiceResult.unsuccessful(CallOutcome.REJECTED, null,
                    ErrorCode.PAYMENT_DECLINED.name(), "The payment was declined. No money was moved."));
        }
    }

    private void handleMissingAssessment(Payment payment, ServiceResult<ExternalAssessment> result) {
        if (result.outcome() == CallOutcome.CONFLICT || result.outcome() == CallOutcome.INVALID_REQUEST) {
            payment.holdForFraudReview(cause(result.errorCode(), result.message()));
        }
        else if (isLastAttempt(payment)) {
            payment.holdForFraudReview(cause(result.errorCode(), NOT_SCREENED_IN_TIME));
        }
        else {
            postpone(payment, result);
        }
    }

    /**
     * A payment that nobody could screen is held, and not called failed: nothing is known about
     * it, and an operator can have the screening repeated.
     */
    @Override
    protected void endUnsent(Payment payment, ServiceResult<?> lastResult) {
        if (lastResult == null && !payment.isAssessed()) {
            payment.holdForFraudReview(cause("FRAUD_SCREENING_UNAVAILABLE", NOT_SCREENED_IN_TIME));
        }
        else {
            super.endUnsent(payment, lastResult);
        }
    }

    /** Returns the first problem, or the destination account if there is none. */
    private ServiceResult<ExternalAccount> checkAccounts(Payment payment) {
        ServiceResult<ExternalAccount> source = checkAccount(payment.getSourceAccountId(), payment);
        return source.succeeded() ? checkAccount(payment.getDestinationAccountId(), payment) : source;
    }

    private ServiceResult<ExternalAccount> checkAccount(UUID accountId, Payment payment) {
        ServiceResult<ExternalAccount> result = accounts.get(accountId);
        if (!result.succeeded()) {
            return result;
        }
        if (!result.value().isActive()) {
            return ServiceResult.unsuccessful(CallOutcome.REJECTED, result.httpStatus(), "ACCOUNT_FROZEN",
                    "Account " + accountId + " is not active.");
        }
        if (!payment.getCurrency().name().equals(result.value().currency())) {
            return ServiceResult.unsuccessful(CallOutcome.REJECTED, result.httpStatus(), "CURRENCY_MISMATCH",
                    "Account " + accountId + " does not use " + payment.getCurrency() + ".");
        }
        return result;
    }

    @Override
    protected void statusChanged(Payment payment) {
        events.statusChanged(payment);
    }

    @Override
    protected OperationType submission() {
        return OperationType.LEDGER_TRANSFER;
    }

    @Override
    protected ServiceResult<LedgerTransaction> send(LedgerClient ledger, Payment payment) {
        if (payment.meets(ControlledFailure.LEDGER_UNAVAILABLE)) {
            return ServiceResult.unsuccessful(CallOutcome.UNAVAILABLE, null,
                    ErrorCode.LEDGER_SERVICE_UNAVAILABLE.name(), "Simulated outage: the ledger was not called.");
        }
        ServiceResult<LedgerTransaction> result = ledger.transfer(payment.getLedgerIdempotencyKey(),
                new TransferCommand(payment.getSourceAccountId(), payment.getDestinationAccountId(),
                        payment.getAmount().amount(), payment.getCurrency().name(), payment.getLedgerReferenceId(),
                        payment.getDescription()));
        // The transfer is committed by now. From here on, this service acts as if it did not know.
        return payment.meets(ControlledFailure.LEDGER_RESPONSE_LOST) && result.succeeded()
                ? ServiceResult.unsuccessful(CallOutcome.UNKNOWN, null, "LEDGER_RESPONSE_LOST",
                        "Simulated loss: the ledger's answer was discarded.")
                : result;
    }

    @Override
    protected boolean matches(Payment payment, LedgerTransaction transaction) {
        return transaction.isTransfer(payment.getLedgerReferenceId(), payment.getSourceAccountId(),
                payment.getDestinationAccountId(), payment.getAmount(), payment.getCurrency());
    }
}
