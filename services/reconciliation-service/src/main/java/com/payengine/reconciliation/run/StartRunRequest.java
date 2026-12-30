package com.payengine.reconciliation.run;

import java.util.UUID;

import com.payengine.reconciliation.operation.OperatorText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Has no field for the operator, whose identity comes from the credentials alone. */
record StartRunRequest(
        @NotNull
        @Schema(description = "A new random ID for every request. Repeat it only to repeat the same request")
        UUID actionId,
        @NotNull RunType type,
        @OperatorText
        @Schema(example = "Check after the maintenance window") String reason) {

    StartRunRequest {
        reason = reason == null ? null : reason.strip();
    }
}
