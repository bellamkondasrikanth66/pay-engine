package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.simulation.LabServices.Sent;
import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(9)
class PaymentRefund implements Simulation {

    private static final BigDecimal BALANCE = new BigDecimal("500.00");

    private static final BigDecimal AMOUNT = new BigDecimal("200.00");

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "payment-refund", "Payment Reversal and Refund",
            "A completed payment of $200 is returned in full without deleting anything from its history.",
            Category.PAYMENT_RELIABILITY, "Compensating transactions", ExecutionType.LIVE,
            List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
            BALANCE, AMOUNT, 4, 1,
            List.of("The payment moves $200.00", "The refund posts one compensating reversal",
                    "The original transfer stays in the ledger", "A repeated refund has no second effect",
                    "Both balances are restored"),
            Duration.ofMillis(2500));

    private final Support support;

    PaymentRefund(Support support) {
        this.support = support;
    }

    @Override
    public SimulationDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        UUID id = payments.pay(null);
        payments.awaitSettled(id);
        Balances paid = payments.capture("After the payment");
        List<Sent> refunds = payments.refundThreeTimes(id);
        PaymentRecord payment = payments.awaitSettled(id);

        run.enter(SimulationStatus.VERIFYING);
        Balances before = payments.capture(PaymentRun.INITIAL);
        Balances after = payments.capture("After the refund");
        List<LedgerRecord> ledger = payments.readLedger();
        Optional<LedgerRecord> transfer = find(ledger, "TRANSFER");
        Optional<LedgerRecord> reversal = find(ledger, "REVERSAL");
        Boolean linked = transfer.isEmpty() || reversal.isEmpty() ? null
                : transfer.get().id().equals(reversal.get().reversalOf());
        Sent first = refunds.getFirst();
        Sent repeated = refunds.get(1);
        run.expect()
                .money("Moved by the payment", AMOUNT, before.source().subtract(paid.source()))
                .text("Status of the payment", "REFUNDED", payment.status())
                .count("Transfers in the ledger", 1, PaymentRun.count(ledger, "TRANSFER"))
                .count("Reversals in the ledger", 1, PaymentRun.count(ledger, "REVERSAL"))
                .holds("The reversal refers to", "The original transfer", linked,
                        Boolean.TRUE.equals(linked) ? "The original transfer" : "Something else")
                .holds("The repeated request returned", "The same refund", repeated.request().duplicate()
                        && first.resourceId() != null && first.resourceId().equals(repeated.resourceId()),
                        repeated.request().duplicate() ? "The same refund" : "HTTP " + repeated.request().httpStatus())
                .text("Answer to another refund", "ALREADY_REFUNDED", String.valueOf(refunds.get(2).request().code()))
                .money("Balance of the paying account", before.source(), after.source())
                .money("Balance of the receiving account", before.destination(), after.destination());
    }

    private static Optional<LedgerRecord> find(List<LedgerRecord> ledger, String type) {
        return ledger.stream().filter(transaction -> transaction.type().equals(type)).findFirst();
    }
}
