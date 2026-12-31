package com.payengine.reconciliation.investigation;

import java.util.UUID;

import com.payengine.reconciliation.operation.OperatorText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Has no field for the operator, whose identity comes from the credentials alone. */
record TestArtifactRequest(
        @NotNull
        @Schema(description = "A new random ID for every action. Repeat it only to repeat the same request")
        UUID actionId,
        @NotNull
        @Schema(description = "The version of the case that the decision is based on", example = "0") Long version,
        @NotNull
        @Schema(description = "The evidence: a registered test run whose report names the transaction") UUID testRunId,
        @OperatorText
        @Size(min = 20)
        @Schema(description = "Why this is a test artifact, in at least 20 characters. Kept permanently",
                example = "Posted by a restarted instance of IdempotencyIT that used the development broker")
        String reason) {

    TestArtifactRequest {
        reason = reason == null ? null : reason.strip();
    }
}
