package com.payengine.ledger.verification;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

record RelatedTransactionsRequest(
        @Size(max = 100) @Schema(description = "References that callers chose for their postings")
        List<UUID> referenceId,
        @Size(max = 100) @Schema(description = "IDs of ledger transactions") List<UUID> transactionId) {

    RelatedTransactionsRequest {
        referenceId = referenceId == null ? List.of() : List.copyOf(referenceId);
        transactionId = transactionId == null ? List.of() : List.copyOf(transactionId);
    }

    @AssertTrue(message = "or transactionId is required")
    @Schema(hidden = true)
    public boolean isReferenceId() {
        return !referenceId.isEmpty() || !transactionId.isEmpty();
    }
}
