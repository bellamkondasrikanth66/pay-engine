package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(3)
class InsufficientBalance implements Simulation {

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "insufficient-balance", "Insufficient Balance",
            "A customer tries to send $500 from an account that holds $100.",
            Category.PAYMENT_RELIABILITY, "Atomic validation in the ledger", ExecutionType.LIVE,
            List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
            new BigDecimal("100.00"), new BigDecimal("500.00"), 1, 1,
            List.of("The payment passes the account and fraud checks", "The ledger refuses it for insufficient funds",
                    "No transfer is posted", "Both balances stay the same"),
            Duration.ofMillis(1500));

    private final Support support;

    InsufficientBalance(Support support) {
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
        PaymentRecord payment = payments.awaitSettled(id);

        run.enter(SimulationStatus.VERIFYING);
        Balances before = payments.capture(PaymentRun.INITIAL);
        Balances after = payments.capture(PaymentRun.FINAL);
        List<LedgerRecord> ledger = payments.readLedger();
        // Only a payment that has passed every other check is sent to the ledger.
        boolean reachedLedger = payments.history(id).stream().anyMatch(change -> change.to().equals("PROCESSING"));
        run.expect()
                .holds("Account and fraud checks", "Passed", reachedLedger, reachedLedger ? "Passed" : "Not passed")
                .text("Status of the payment", "REJECTED", payment.status())
                .text("Reason", "INSUFFICIENT_FUNDS", String.valueOf(payment.failureCode()))
                .count("Transfers in the ledger", 0, PaymentRun.count(ledger, "TRANSFER"))
                .money("Balance of the paying account", before.source(), after.source())
                .money("Balance of the receiving account", before.destination(), after.destination());
    }
}
