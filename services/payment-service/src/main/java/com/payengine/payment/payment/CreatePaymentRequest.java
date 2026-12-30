package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.util.UUID;

import com.payengine.payment.idempotency.ClientText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreatePaymentRequest(
        @NotNull UUID sourceAccountId,
        @NotNull UUID destinationAccountId,
        @NotNull @Schema(example = "200.00") BigDecimal amount,
        @NotNull @Schema(example = "USD") String currency,
        @Size(max = ClientText.MAX_LENGTH)
        @Pattern(regexp = ClientText.PATTERN, message = ClientText.PATTERN_MESSAGE)
        @Schema(example = "Payment for services")
        String description) {

    public CreatePaymentRequest {
        description = ClientText.normalize(description);
    }
}
