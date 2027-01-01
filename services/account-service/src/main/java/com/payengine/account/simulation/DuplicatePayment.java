package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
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
@Order(1)
class DuplicatePayment implements Simulation {

    private static final int REQUESTS = 5;

    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "duplicate-payment", "Duplicate Payment",
            "A customer clicks Pay five times because the first request seems slow. Only one payment may happen.",
            Category.PAYMENT_RELIABILITY, "Durable idempotency", ExecutionType.LIVE,
            List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
            new BigDecimal("500.00"), AMOUNT, REQUESTS, 1,
            List.of("Five identical requests are answered", "One payment is stored", "One ledger transfer is posted",
                    "Four requests are recognized as duplicates", "Exactly $100.00 moves"),
            Duration.ofMillis(1500));

    private final Support support;

    DuplicatePayment(Support support) {
        this.support = support;
    }

    @Override
    public SimulationDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        List<Sent> sent = payments.payTogether(REQUESTS, number -> payments.key("payment"));
        UUID id = sent.getFirst().resourceId();
        PaymentRecord payment = payments.awaitSettled(id);

        run.enter(SimulationStatus.VERIFYING);
        Balances before = payments.capture(PaymentRun.INITIAL);
        Balances after = payments.capture(PaymentRun.FINAL);
        List<LedgerRecord> ledger = payments.readLedger();
        long duplicates = sent.stream().filter(each -> each.request().duplicate()).count();
        if (duplicates > 0) {
            run.observe("duplicates", new SimulationStep("Duplicate requests recognized",
                    duplicates + " of " + sent.size() + " requests got the payment that existed already",
                    "Payment Service", sent.getLast().request().sentAt()));
        }
        run.expect()
                .count("Requests answered", REQUESTS, (long) sent.size())
                // After an interruption, all five requests are sent again, and then all five are duplicates.
                .atLeast("Requests recognized as duplicates", REQUESTS - 1, duplicates)
                .holds("Payment named by all answers", "The same one",
                        sent.stream().allMatch(each -> id.equals(each.resourceId())),
                        sent.stream().map(Sent::resourceId).distinct().count() + " payment(s)")
                .count("Payments stored", 1, (long) payments.findPayments().size())
                .text("Status of the payment", "COMPLETED", payment.status())
                .count("Transfers in the ledger", 1, PaymentRun.count(ledger, "TRANSFER"))
                .money("Taken from the paying account", AMOUNT, before.source().subtract(after.source()))
                .money("Added to the receiving account", AMOUNT, after.destination().subtract(before.destination()));
    }
}
