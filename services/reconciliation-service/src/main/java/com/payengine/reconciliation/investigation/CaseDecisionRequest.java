package com.payengine.reconciliation.investigation;

import java.util.UUID;

import com.payengine.reconciliation.operation.OperatorText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Has no field for the operator, whose identity comes from the credentials alone. */
record CaseDecisionRequest(
        @NotNull
        @Schema(description = "A new random ID for every action. Repeat it only to repeat the same request")
        UUID actionId,
        @NotNull
        @Schema(description = "The version of the case that the decision is based on", example = "0") Long version,
        @OperatorText
        @Schema(description = "Kept permanently", example = "Created by the examples of an earlier phase")
        String reason) {

    CaseDecisionRequest {
        reason = reason == null ? null : reason.strip();
    }
}
