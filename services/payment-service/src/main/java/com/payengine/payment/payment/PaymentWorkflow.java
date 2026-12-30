package com.payengine.payment.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.payment.client.AccountClient;
import com.payengine.payment.client.CallOutcome;
import com.payengine.payment.client.ExternalAccount;
import com.payengine.payment.client.LedgerClient;
import com.payengine.payment.client.LedgerTransaction;
import com.payengine.payment.client.ServiceResult;
import com.payengine.payment.client.TransferCommand;
import com.payengine.payment.event.PaymentEvents;
import com.payengine.payment.workflow.Lease;
import com.payengine.payment.workflow.LedgerWorkflow;
import com.payengine.payment.workflow.ServiceCall;
import com.payengine.payment.workflow.ServiceCall.OperationType;
import com.payengine.payment.workflow.WorkflowSupport;

import org.springframework.stereotype.Component;

/** Checks the accounts and has the ledger transfer the money. */
@Component
public class PaymentWorkflow extends LedgerWorkflow<Payment> {

    private final AccountClient accounts;

    private final PaymentEvents events;

    PaymentWorkflow(PaymentRepository payments, AccountClient accounts, LedgerClient ledger,
            PaymentEvents events, WorkflowSupport support) {
        super(payments, ledger, support);
        this.accounts = accounts;
        this.events = events;
    }

    /** Runs again on every retry, because an account may have been frozen in the meantime. */
    @Override
    protected Optional<List<ServiceCall<?>>> prepare(Payment payment, Lease lease) {
        if (payment.getStatus() != PaymentStatus.VALIDATING) {
            update(payment, lease, List.of(),
                    current -> current.startValidation(cause(null, "The accounts are being checked.")));
        }
        ServiceCall<ExternalAccount> check = ServiceCall.make(OperationType.ACCOUNT_VALIDATION, clock(),
                () -> checkAccounts(payment));
        ServiceResult<ExternalAccount> result = check.result();
        if (result.succeeded()) {
            return Optional.of(List.of(check));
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
        return ledger.transfer(payment.getLedgerIdempotencyKey(), new TransferCommand(
                payment.getSourceAccountId(), payment.getDestinationAccountId(), payment.getAmount().amount(),
                payment.getCurrency().name(), payment.getLedgerReferenceId(), payment.getDescription()));
    }

    @Override
    protected boolean matches(Payment payment, LedgerTransaction transaction) {
        return transaction.isTransfer(payment.getLedgerReferenceId(), payment.getSourceAccountId(),
                payment.getDestinationAccountId(), payment.getAmount(), payment.getCurrency());
    }
}
