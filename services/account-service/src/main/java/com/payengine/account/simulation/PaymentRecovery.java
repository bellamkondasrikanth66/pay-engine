package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.simulation.LabServices.StatusChange;
import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** One payment meets a failure on its first attempt. The payment service's normal recovery finishes it. */
class PaymentRecovery implements Simulation {

    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    private static final BigDecimal BALANCE = new BigDecimal("500.00");

    private final Support support;

    private final SimulationDefinition definition;

    private final ControlledFailure failure;

    private PaymentRecovery(Support support, SimulationDefinition definition, ControlledFailure failure) {
        this.support = support;
        this.definition = definition;
        this.failure = failure;
    }

    @Override
    public SimulationDefinition definition() {
        return definition;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        UUID id = payments.pay(failure);
        PaymentRecord payment = payments.awaitSettled(id);

        run.enter(SimulationStatus.VERIFYING);
        Balances before = payments.capture(PaymentRun.INITIAL);
        Balances after = payments.capture(PaymentRun.FINAL);
        List<LedgerRecord> ledger = payments.readLedger();
        boolean lost = failure == ControlledFailure.LEDGER_RESPONSE_LOST;
        Optional<StatusChange> interruption = payments.history(id).stream()
                .filter(change -> change.to().equals(lost ? "PENDING_CONFIRMATION" : "RETRY_SCHEDULED")).findFirst();
        Optional<Instant> transfer = ledger.stream().filter(each -> each.type().equals("TRANSFER")).findFirst()
                .map(LedgerRecord::createdAt);
        // Null, and so not verified, if one of the two was not observed.
        Boolean transferWasFirst = interruption.isEmpty() || transfer.isEmpty() ? null
                : transfer.get().isBefore(interruption.get().at());
        run.expect().text("Payment after the failure", lost ? "PENDING_CONFIRMATION" : "RETRY_SCHEDULED",
                interruption.map(StatusChange::to).orElse("Not interrupted"));
        if (lost) {
            run.expect().holds("Transfer and lost answer", "Transfer first", transferWasFirst,
                    Boolean.TRUE.equals(transferWasFirst) ? "Transfer first" : "Answer lost first");
        }
        else {
            run.expect().holds("Money moved during the outage", "No", transferWasFirst == null ? null
                    : !transferWasFirst, Boolean.TRUE.equals(transferWasFirst) ? "Yes" : "No");
        }
        run.expect()
                .text("Status after the recovery", "COMPLETED", payment.status())
                .count("Payments stored", 1, (long) payments.findPayments().size())
                .count("Transfers in the ledger", 1, PaymentRun.count(ledger, "TRANSFER"))
                .money("Taken from the paying account", AMOUNT, before.source().subtract(after.source()))
                .money("Added to the receiving account", AMOUNT, after.destination().subtract(before.destination()));
    }

    @Configuration(proxyBeanMethods = false)
    static class Scenarios {

        @Bean
        @Order(6)
        PaymentRecovery lostResponse(Support support) {
            return new PaymentRecovery(support, new SimulationDefinition(
                    "lost-response", "Lost Payment Response",
                    "The ledger moves the money, but its answer never reaches the payment service.",
                    Category.FAILURE_RECOVERY, "Recovery of ambiguous outcomes", ExecutionType.CONTROLLED_FAILURE,
                    List.of("Payment Service", "Ledger Service"), BALANCE, AMOUNT, 1, 1,
                    List.of("The payment waits for proof, and is not repeated blindly",
                            "Recovery finds the transfer by its reference", "The payment is completed",
                            "The ledger has exactly one transfer"),
                    Duration.ofMillis(5300)), ControlledFailure.LEDGER_RESPONSE_LOST);
        }

        @Bean
        @Order(7)
        PaymentRecovery serviceOutage(Support support) {
            return new PaymentRecovery(support, new SimulationDefinition(
                    "service-outage", "Service Outage Recovery",
                    "The ledger cannot be reached for a moment while a payment is being processed.",
                    Category.FAILURE_RECOVERY, "Retry with backoff and durable state",
                    ExecutionType.CONTROLLED_FAILURE, List.of("Payment Service", "Ledger Service"), BALANCE, AMOUNT,
                    1, 1,
                    List.of("The payment is not called completed during the outage", "A retry is stored and scheduled",
                            "The retry completes the payment", "The ledger has exactly one transfer"),
                    Duration.ofMillis(5300)), ControlledFailure.LEDGER_UNAVAILABLE);
        }
    }
}
