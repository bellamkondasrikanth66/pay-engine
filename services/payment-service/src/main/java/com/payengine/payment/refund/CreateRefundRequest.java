package com.payengine.payment.refund;

import com.payengine.payment.idempotency.ClientText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Has no amount, because a refund always covers the whole payment. */
public record CreateRefundRequest(
        @NotBlank
        @Size(max = ClientText.MAX_LENGTH)
        @Pattern(regexp = ClientText.PATTERN, message = ClientText.PATTERN_MESSAGE)
        @Schema(example = "Customer requested refund")
        String reason) {

    public CreateRefundRequest {
        reason = ClientText.normalize(reason);
    }
}
