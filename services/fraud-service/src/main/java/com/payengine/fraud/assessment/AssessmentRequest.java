package com.payengine.fraud.assessment;

import java.math.BigDecimal;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** There is no time in it, because this service decides when an assessment took place. */
record AssessmentRequest(
        @NotNull @Schema(description = "Identifies the assessment. Repeating it returns the first result")
        UUID paymentId,
        @NotNull UUID sourceAccountId,
        @NotNull UUID destinationAccountId,
        @NotNull @Schema(example = "250.00") BigDecimal amount,
        @NotNull @Schema(example = "USD") String currency) {

    PaymentToAssess toPayment() {
        return new PaymentToAssess(paymentId, sourceAccountId, destinationAccountId, amount, currency);
    }
}
