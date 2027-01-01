package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import com.payengine.account.simulation.LedgerComparison.Scope;
import com.payengine.account.simulation.SimulationDefinition.Category;
import tools.jackson.databind.JsonNode;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Compares the payments of the visitor's workspace, and of the lab, with the ledger. It only reads,
 * and only what belongs to these two workspaces.
 */
@Component
@Order(10)
class FinancialIntegrity implements Simulation {

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "financial-integrity", "Financial Integrity Check",
            "An independent check proves that payments, balances and ledger entries of your workspace agree.",
            Category.FINANCIAL_INTEGRITY, "Double-entry accounting and reconciliation", ExecutionType.LIVE,
            List.of("Ledger Service", "Payment Service", "Reconciliation Service"), null, null, 0, 0,
            List.of("Debits equal credits", "Every balance matches its ledger entries",
                    "No customer balance is negative", "Every completed payment and refund has its posting",
                    "Held and rejected payments have none"),
            Duration.ofMillis(1000));

    private final LabServices services;

    private final LedgerComparison comparison;

    FinancialIntegrity(LabServices services, LedgerComparison comparison) {
        this.services = services;
        this.comparison = comparison;
    }

    @Override
    public SimulationDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void run(Execution run) {
        run.enter(SimulationStatus.PREPARING);
        run.enter(SimulationStatus.RUNNING);
        run.once("scope", Boolean.class, () -> true, done -> SimulationStep.now("Scope fixed",
                "Your workspace and your simulations. Nothing is changed"));
        Instant to = Instant.now();
        examine(run, "Your workspace", to, false);
        // Without an earlier simulation there is no lab with records, and nothing to check in it.
        if (run.hasLabRecords()) {
            examine(run, "Your simulations", to, true);
        }
        else {
            run.note("No other simulation has created records yet, so only your workspace was examined.");
        }
        readReconciliation(run);
        run.enter(SimulationStatus.VERIFYING);
    }

    private void examine(Execution run, String label, Instant to, boolean lab) {
        JsonNode integrity = read(run, lab, services::ledgerIntegrity);
        Scope scope = read(run, lab, () -> comparison.compare(to));
        long transactions = integrity.path("transactionsChecked").asLong();
        run.observe("ledger-" + label, new SimulationStep("Ledger recalculated: " + label.toLowerCase(Locale.ROOT),
                transactions + " transactions in " + integrity.path("accountsChecked").asLong() + " accounts",
                "Ledger Service", LabServices.instant(integrity, "checkedAt")));
        run.observe("payments-" + label, SimulationStep.now("Payments compared: " + label.toLowerCase(Locale.ROOT),
                scope.payments() + " payments with " + scope.transactions() + " postings"));

        BigDecimal funding = LabServices.money(integrity, "systemFunding");
        BigDecimal liabilities = LabServices.money(integrity, "customerLiabilities");
        run.expect()
                .count(label + ": transactions with unequal debits and credits", 0,
                        size(integrity, "unbalancedTransactions"))
                .count(label + ": balances that differ from their entries", 0, size(integrity, "balanceDiscrepancies"))
                .count(label + ": negative customer balances", 0, size(integrity, "negativeBalances"))
                .money(label + ": money owed to customers equals the funding", funding, liabilities)
                .count(label + ": completed payments without their transfer", 0, scope.missingTransfers())
                .count(label + ": refunds without their reversal", 0, scope.missingReversals())
                .count(label + ": held or rejected payments with a posting", 0, scope.unauthorizedPostings())
                .count(label + ": postings without a payment or refund", 0, scope.unexplainedPostings())
                .count(label + ": records of an unknown account", 0, scope.foreignRecords());
        run.note("%s: %d payments and %d ledger transactions were examined.".formatted(label, scope.payments(),
                transactions));
        if (scope.unfinished() > 0) {
            run.note("%s: %d payments are not finished yet and were not compared.".formatted(label,
                    scope.unfinished()));
        }
    }

    /** The regular reconciliation looks at a workspace some minutes after it was created, and then again. */
    private void readReconciliation(Execution run) {
        JsonNode summary = services.reconciliationSummary();
        String last = LabServices.optionalText(summary, "lastSuccessfulRunAt");
        if (last == null) {
            run.note("The automatic reconciliation has not examined your workspace yet. This check does not replace it.");
            return;
        }
        run.observe("reconciliation", new SimulationStep("Latest reconciliation read",
                summary.path("matchedPayments").asLong() + " payments matched", "Reconciliation Service",
                Instant.parse(last)));
        run.expect().count("Differences confirmed by the reconciliation service", 0,
                summary.path("confirmedDiscrepancies").asLong());
        long open = summary.path("inconclusiveRecords").asLong();
        long waiting = summary.path("pendingVerification").asLong();
        if (open + waiting > 0) {
            run.note("The reconciliation service still has to verify %d records.".formatted(open + waiting));
        }
    }

    /** Null, and so not verified, if the ledger had to cut off its lists. */
    private static Long size(JsonNode integrity, String list) {
        JsonNode items = integrity.path(list);
        boolean complete = items.isArray() && !integrity.path("truncated").asBoolean(true);
        return complete || items.size() > 0 ? Long.valueOf(items.size()) : null;
    }

    private static <T> T read(Execution run, boolean lab, Supplier<T> action) {
        return lab ? run.inLab(action) : action.get();
    }
}
