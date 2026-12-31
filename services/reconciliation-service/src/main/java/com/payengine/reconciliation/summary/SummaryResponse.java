package com.payengine.reconciliation.summary;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

record SummaryResponse(
        @Schema(description = "True only if the latest run was clean, and nothing is open, inconclusive or pending "
                + "since then") boolean clean,
        @Schema(description = "Payments that were compared at least once") long paymentsExamined,
        @Schema(description = "Ledger transactions that were compared at least once")
        long ledgerTransactionsExamined,
        @Schema(description = "Payments whose transfer and refund match the ledger") long matchedPayments,
        @Schema(description = "Reversals that match a refund") long matchedReversals,
        @Schema(description = "Records that are correct without a counterpart, like deposits and rejected payments")
        long expectedWithoutCounterpart,
        @Schema(description = "Records without a finding that wait for a verification: new or changed, "
                + "unfinished, or with a difference that may be normal delay") long pendingVerification,
        @Schema(description = "Open findings of the category FINANCIAL_DISCREPANCY. Inconclusive and "
                + "acknowledged ones are not included") long confirmedDiscrepancies,
        @Schema(description = "Of these, findings with severity HIGH or CRITICAL") long highSeverityFindings,
        @Schema(description = "Open findings whose evidence is missing or contradicts itself")
        long inconclusiveRecords,
        @Schema(description = "Historical transactions without a payment that the ledger has undone completely and "
                + "that an operator accepted")
        long acknowledgedExceptions,
        @Schema(description = "Transactions that neither service knows and that the report of a test run proves to be "
                + "from a test") long acknowledgedTestArtifacts,
        @Schema(description = "Cases that are neither resolved nor acknowledged, whatever the category of their "
                + "finding") long openCases,
        @Schema(description = "Cases that evidence has resolved") long resolvedCases,
        @Schema(description = "Cases that an operator has closed by an acknowledgement") long acknowledgedCases,
        @Schema(description = "The money that confirmedDiscrepancies are about. Several findings about the same "
                + "payment or transfer count once, with the highest amount") List<Amount> amountsUnderInvestigation,
        @Schema(description = "The money that inconclusiveRecords are about. It is unknown whether it moved")
        List<Amount> inconclusiveAmounts,
        @Schema(description = "The money that acknowledgedExceptions are about")
        List<Amount> acknowledgedExceptionAmounts,
        @Schema(description = "The simulated money that acknowledgedTestArtifacts are about. It never moved")
        List<Amount> acknowledgedTestArtifactAmounts,
        @Schema(description = "When the latest run that examined its whole scope ended")
        Instant lastSuccessfulRunAt,
        @Schema(description = "The same for runs that covered all records") Instant lastFullRunAt,
        @Schema(description = "Result of the latest finished run, whether or not it was successful")
        String latestRunResult,
        @Schema(description = "What the ledger said about itself; null before the first check")
        LedgerState ledger) {

    record Amount(String currency, BigDecimal amount) {
    }

    record LedgerState(
            Instant checkedAt,
            @Schema(description = "Whether all balances and transactions agree with the journal") boolean consistent,
            BigDecimal systemFunding,
            BigDecimal customerLiabilities,
            String currency) {
    }
}
