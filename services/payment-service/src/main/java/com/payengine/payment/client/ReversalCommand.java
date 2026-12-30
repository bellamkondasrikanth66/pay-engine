package com.payengine.payment.client;

import java.util.UUID;

/** The body of a ledger reversal, which has no amount because it is always for the full sum. */
public record ReversalCommand(UUID referenceId, String description) {
}
