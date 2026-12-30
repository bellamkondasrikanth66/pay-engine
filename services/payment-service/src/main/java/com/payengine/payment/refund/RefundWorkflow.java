package com.payengine.payment.refund;

import com.payengine.payment.client.LedgerClient;
import com.payengine.payment.client.LedgerTransaction;
import com.payengine.payment.client.ReversalCommand;
import com.payengine.payment.client.ServiceResult;
import com.payengine.payment.event.PaymentEvents;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.workflow.LedgerWorkflow;
import com.payengine.payment.workflow.ServiceCall.OperationType;
import com.payengine.payment.workflow.WorkflowSupport;

import org.springframework.stereotype.Component;

/**
 * Has the ledger reverse the payment's transaction. The accounts are not checked first,
 * because the ledger allows reversals for frozen accounts and checks the balance itself.
 */
@Component
public class RefundWorkflow extends LedgerWorkflow<Refund> {

    private final PaymentEvents events;

    RefundWorkflow(RefundRepository refunds, LedgerClient ledger, PaymentEvents events, WorkflowSupport support) {
        super(refunds, ledger, support);
        this.events = events;
    }

    @Override
    protected void statusChanged(Refund refund) {
        events.statusChanged(refund);
    }

    @Override
    protected OperationType submission() {
        return OperationType.LEDGER_REVERSAL;
    }

    @Override
    protected ServiceResult<LedgerTransaction> send(LedgerClient ledger, Refund refund) {
        return ledger.reverse(refund.getLedgerIdempotencyKey(), refund.getOriginalLedgerTransactionId(),
                new ReversalCommand(refund.getLedgerReferenceId(), refund.getReason()));
    }

    @Override
    protected boolean matches(Refund refund, LedgerTransaction transaction) {
        Payment payment = refund.getPayment();
        return transaction.isReversal(refund.getLedgerReferenceId(), refund.getOriginalLedgerTransactionId(),
                payment.getDestinationAccountId(), payment.getSourceAccountId(), refund.getAmount(),
                refund.getCurrency());
    }
}
