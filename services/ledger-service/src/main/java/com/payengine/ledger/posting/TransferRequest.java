package com.payengine.ledger.posting;

import java.math.BigDecimal;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record TransferRequest(
        @NotNull UUID sourceAccountId,
        @NotNull UUID destinationAccountId,
        @NotNull @Schema(example = "200.00") BigDecimal amount,
        @NotNull @Schema(example = "USD") String currency,
        @NotNull UUID referenceId,
        @Size(max = Descriptions.MAX_LENGTH)
        @Pattern(regexp = Descriptions.PATTERN, message = Descriptions.PATTERN_MESSAGE)
        @Schema(example = "Simulated transfer")
        String description) {

    public TransferRequest {
        description = Descriptions.normalize(description);
    }
}
