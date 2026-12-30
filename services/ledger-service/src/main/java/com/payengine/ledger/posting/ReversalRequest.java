package com.payengine.ledger.posting;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Has no amount, because a reversal always covers the whole transaction. */
public record ReversalRequest(
        @NotNull UUID referenceId,
        @Size(max = Descriptions.MAX_LENGTH)
        @Pattern(regexp = Descriptions.PATTERN, message = Descriptions.PATTERN_MESSAGE)
        @Schema(example = "Sent by mistake")
        String description) {

    public ReversalRequest {
        description = Descriptions.normalize(description);
    }
}
