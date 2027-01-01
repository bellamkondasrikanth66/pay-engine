package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.simulation.LabServices.Alert;
import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/** One large payment and the decision of the fraud rules that every other payment meets, too. */
class FraudScreening implements Simulation {

    private final Support support;

    private final SimulationDefinition definition;

    private final String expectedStatus;

    private final String expectedCode;

    private final String expectedSeverity;

    private FraudScreening(Support support, SimulationDefinition definition, String expectedStatus,
            String expectedCode, String expectedSeverity) {
        this.support = support;
        this.definition = definition;
        this.expectedStatus = expectedStatus;
        this.expectedCode = expectedCode;
        this.expectedSeverity = expectedSeverity;
    }

    @Override
    public SimulationDefinition definition() {
        return definition;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        UUID id = payments.pay(null);
        PaymentRecord payment = payments.awaitSettled(id);

        run.enter(SimulationStatus.VERIFYING);
        Optional<Alert> alert = payments.findAlert(id);
        Balances before = payments.capture(PaymentRun.INITIAL);
        Balances after = payments.capture(PaymentRun.FINAL);
        List<LedgerRecord> ledger = payments.readLedger();
        boolean funded = before.source().compareTo(definition.amount()) >= 0;
        run.expect()
                .holds("Funds for the payment", "Sufficient", funded, funded ? "Sufficient" : "Not sufficient")
                .text("Status of the payment", expectedStatus, payment.status())
                .text("Reason", expectedCode, String.valueOf(payment.failureCode()))
                .text("Severity of the fraud alert", expectedSeverity, alert.map(Alert::severity).orElse("No alert"))
                .count("Transfers in the ledger", 0, PaymentRun.count(ledger, "TRANSFER"))
                .money("Balance of the paying account", before.source(), after.source())
                .money("Balance of the receiving account", before.destination(), after.destination());
    }

    @Configuration(proxyBeanMethods = false)
    static class Scenarios {

        @Bean
        @Order(4)
        FraudScreening highValuePayment(Support support) {
            return new FraudScreening(support, new SimulationDefinition(
                    "high-value-payment", "High-Value Payment Review",
                    "An unusually large payment of $6,000 has to be looked at before any money moves.",
                    Category.FRAUD_DETECTION, "Risk-based screening", ExecutionType.LIVE,
                    List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
                    new BigDecimal("8000.00"), new BigDecimal("6000.00"), 1, 1,
                    List.of("The fraud rules ask for a review", "The payment is held, and not rejected",
                            "No transfer is posted", "Both balances stay the same"),
                    Duration.ofMillis(1500)), "FRAUD_REVIEW", "FRAUD_REVIEW_REQUIRED", "MEDIUM");
        }

        @Bean
        @Order(5)
        FraudScreening fraudulentPayment(Support support) {
            return new FraudScreening(support, new SimulationDefinition(
                    "fraudulent-payment", "Fraudulent Payment Detection",
                    "A payment of $10,000 reaches the limit at which the fraud rules decline every payment.",
                    Category.FRAUD_DETECTION, "Rule-based fraud prevention", ExecutionType.LIVE,
                    List.of("Payment Service", "Account Service", "Fraud Service", "Ledger Service"),
                    new BigDecimal("12000.00"), new BigDecimal("10000.00"), 1, 1,
                    List.of("The account has enough money", "The fraud rules decline the payment",
                            "The ledger never receives a request", "Both balances stay the same"),
                    Duration.ofMillis(1500)), "REJECTED", "PAYMENT_DECLINED", "HIGH");
        }
    }
}
