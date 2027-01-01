package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import com.payengine.account.simulation.LabServices.Sent;
import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(2)
class ConcurrentPayments implements Simulation {

    private static final int REQUESTS = 5;

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "concurrent-payments", "Concurrent Payments",
            "Five payments of $100 start at the same moment, but the account holds only $250.",
            Category.CONCURRENCY, "Row-level locking in one database transaction", ExecutionType.LIVE,
            List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
            new BigDecimal("250.00"), new BigDecimal("100.00"), REQUESTS, REQUESTS,
            List.of("Five different payments are attempted", "Two payments succeed",
                    "Three are rejected for insufficient funds", "The paying account keeps $50.00",
                    "No balance becomes negative"),
            Duration.ofMillis(1200));

    private final Support support;

    ConcurrentPayments(Support support) {
        this.support = support;
    }

    @Override
    public SimulationDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        List<Sent> sent = payments.payTogether(REQUESTS, number -> payments.key("payment-" + number));
        List<PaymentRecord> settled = payments.awaitAllSettled(sent.stream().map(Sent::resourceId).toList());

        run.enter(SimulationStatus.VERIFYING);
        Balances after = payments.capture(PaymentRun.FINAL);
        List<LedgerRecord> ledger = payments.readLedger();
        int negative = run.inLab(() -> support.services().ledgerIntegrity().path("negativeBalances").size());
        run.expect()
                .count("Payments stored", REQUESTS, (long) payments.findPayments().size())
                .count("Payments completed", 2, count(settled, "COMPLETED", null))
                .count("Rejected for insufficient funds", 3, count(settled, "REJECTED", "INSUFFICIENT_FUNDS"))
                .count("Transfers in the ledger", 2, PaymentRun.count(ledger, "TRANSFER"))
                .money("Balance of the paying account", new BigDecimal("50.00"), after.source())
                .money("Balance of the receiving account", new BigDecimal("200.00"), after.destination())
                .count("Negative balances found by the ledger", 0, (long) negative);
    }

    private static long count(List<PaymentRecord> payments, String status, String failureCode) {
        return payments.stream().filter(payment -> payment.status().equals(status)
                && (failureCode == null || failureCode.equals(payment.failureCode()))).count();
    }
}
