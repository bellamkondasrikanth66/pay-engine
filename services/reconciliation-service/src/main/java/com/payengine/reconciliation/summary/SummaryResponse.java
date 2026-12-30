package com.payengine.reconciliation.summary;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

record SummaryResponse(
        @Schema(description = "Payments that were compared at least once") long paymentsExamined,
        @Schema(description = "Ledger transactions that were compared at least once")
        long ledgerTransactionsExamined,
        @Schema(description = "Payments whose transfer and refund match the ledger") long matchedPayments,
        @Schema(description = "Reversals that match a refund") long matchedReversals,
        @Schema(description = "Records that are correct without a counterpart, like deposits and rejected payments")
        long expectedWithoutCounterpart,
        @Schema(description = "Records that are unfinished, too new or not compared yet") long pendingVerification,
        @Schema(description = "Confirmed findings that are not acknowledged") long confirmedDiscrepancies,
        @Schema(description = "Of these, findings with severity HIGH or CRITICAL") long highSeverityFindings,
        @Schema(description = "Findings that are still true, but have no financial effect and were accepted")
        long acknowledgedExceptions,
        long openCases,
        @Schema(description = "The money that confirmed findings are about. Several findings about the same payment "
                + "or transfer count once, with the highest amount") List<Amount> amountsUnderInvestigation,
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
