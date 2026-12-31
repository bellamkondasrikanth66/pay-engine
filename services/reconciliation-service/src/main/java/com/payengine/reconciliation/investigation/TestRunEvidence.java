package com.payengine.reconciliation.investigation;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/** A registered test run whose own report names a ledger transaction. */
record TestRunEvidence(
        UUID testRunId,
        @Schema(example = "com.payengine.ledger.posting.IdempotencyIT") String testClass,
        @Schema(description = "The Git commit that was tested") String sourceCommit,
        String reportName,
        @Schema(description = "Identifies the report file") String reportSha256,
        Instant startedAt,
        Instant finishedAt,
        String registeredBy,
        Instant registeredAt,
        @Schema(description = "When the ledger under test logged that it had posted the transaction") Instant loggedAt,
        @Schema(description = "Whether the report also agrees with the reference, type and time of the event, and no "
                + "scan of the ledger has ever returned the transaction") boolean matching) {
}
