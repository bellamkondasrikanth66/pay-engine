package com.payengine.reconciliation.run;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record RunResponse(
        UUID id,
        RunType type,
        RunTrigger trigger,
        @Schema(description = "The operator; null for a scheduled run") String requestedBy,
        RunStatus status,
        @Schema(description = "Null until the run has finished") RunResult result,
        @Schema(description = "Records from this time; null means from the beginning") Instant scanFrom,
        @Schema(description = "Records until this time. Later ones belong to the next run") Instant cutoff,
        @Schema(description = "How far the run has come, or where it stopped") RunPhase phase,
        Counts counts,
        @Schema(description = "Records that are known but were not examined; more may be unknown if a scan was not "
                + "finished. Null until the run has finished", example = "0") Integer notExamined,
        @Schema(description = "Findings that were neither resolved nor acknowledged at the end of the "
                + "run, including older and inconclusive ones")
        Integer openFindings,
        Integer acknowledgedFindings,
        @Schema(description = "Why the run was interrupted or could not examine everything",
                example = "LEDGER_SERVICE_UNAVAILABLE") String errorCode,
        String errorDetail,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        @Schema(description = "From the first start to the end, including interruptions") Long durationMs) {

    @Schema(description = "Every examined record has exactly one of the outcomes matched, expected, pending, "
            + "inconclusive or discrepancy")
    record Counts(int paymentsScanned, int transactionsScanned, int paymentsExamined, int transactionsExamined,
            int matched, int expected, int pending, int inconclusive, int discrepancies, int findingsRechecked) {
    }

    static RunResponse from(ReconciliationRun run) {
        return new RunResponse(run.id(), run.type(), run.trigger(), run.requestedBy(), run.status(), run.result(),
                run.scanFrom(), run.cutoff(), run.phase(),
                new Counts(run.paymentsScanned(), run.transactionsScanned(), run.paymentsExamined(),
                        run.transactionsExamined(), run.matched(), run.expected(), run.pending(), run.inconclusive(),
                        run.discrepancies(), run.findingsRechecked()),
                run.notExamined(), run.openFindings(), run.acknowledgedFindings(), run.errorCode(),
                run.errorDetail(), run.createdAt(), run.startedAt(), run.finishedAt(),
                run.finishedAt() == null ? null : Duration.between(run.startedAt(), run.finishedAt()).toMillis());
    }
}
