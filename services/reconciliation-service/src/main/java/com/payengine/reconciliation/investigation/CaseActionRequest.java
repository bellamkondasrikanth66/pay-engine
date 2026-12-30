package com.payengine.reconciliation.investigation;

import java.util.UUID;

import com.payengine.reconciliation.operation.OperatorText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Has no field for the operator, whose identity comes from the credentials alone. */
record CaseActionRequest(
        @NotNull
        @Schema(description = "A new random ID for every action. Repeat it only to repeat the same request")
        UUID actionId,
        @OperatorText
        @Schema(description = "The reason, or the text of a note. Kept permanently",
                example = "Compared with the ledger's documentation examples") String reason) {

    CaseActionRequest {
        reason = reason == null ? null : reason.strip();
    }
}
