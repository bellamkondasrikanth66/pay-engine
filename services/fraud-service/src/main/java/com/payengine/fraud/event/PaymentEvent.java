package com.payengine.fraud.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.fraud.activity.PaymentOutcome;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * A valid event of a supported version. This is the service's own view of the contract in
 * {@code contracts/events}: it names only the fields used here and ignores all others.
 *
 * @param outcome null if the event does not end a payment, or its type is unknown
 * @param details null exactly if there is no outcome
 */
record PaymentEvent(Envelope envelope, PaymentOutcome outcome, Details details) {

    record Envelope(
            @NotNull UUID eventId,
            @NotBlank @Size(max = 50) String eventType,
            @NotNull UUID workspaceId,
            @NotNull UUID aggregateId,
            @NotNull @Positive Long aggregateSequence,
            @NotNull @Pattern(regexp = "[A-Za-z0-9._-]{1,64}") String correlationId,
            @NotNull Instant occurredAt,
            @NotNull JsonNode payload) {
    }

    record Details(
            @NotNull UUID paymentId,
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @Pattern(regexp = "[0-9]{1,17}\\.[0-9]{2}") String amount,
            @NotNull @Pattern(regexp = "USD") String currency,
            @Size(max = 50) String reasonCode) {

        BigDecimal amountAsDecimal() {
            return new BigDecimal(amount);
        }
    }
}
