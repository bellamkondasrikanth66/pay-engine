package com.payengine.payment.client;

import java.math.BigDecimal;
import java.util.UUID;

/** The body of a ledger transfer. Repeating a transfer must send exactly the same values. */
public record TransferCommand(UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount, String currency,
        UUID referenceId, String description) {
}
