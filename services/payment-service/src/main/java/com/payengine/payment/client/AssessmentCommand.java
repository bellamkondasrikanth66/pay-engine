package com.payengine.payment.client;

import java.math.BigDecimal;
import java.util.UUID;

/** Asks the fraud service about one payment. Repeating it returns the same assessment. */
public record AssessmentCommand(UUID paymentId, UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount,
        String currency) {
}
