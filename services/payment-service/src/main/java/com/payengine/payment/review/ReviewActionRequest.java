package com.payengine.payment.review;

import java.util.UUID;

import com.payengine.payment.idempotency.ClientText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Has no field for the operator, whose identity comes from the credentials alone. */
record ReviewActionRequest(
        @NotNull
        @Schema(description = "A new random ID for every decision. Repeat it only to repeat the same request")
        UUID actionId,
        @NotBlank
        @Size(max = ClientText.MAX_LENGTH)
        @Pattern(regexp = ClientText.PATTERN, message = ClientText.PATTERN_MESSAGE)
        @Schema(description = "Kept permanently and visible to operators only",
                example = "Customer confirmed the payment by phone")
        String reason) {

    ReviewActionRequest {
        reason = ClientText.normalize(reason);
    }
}
