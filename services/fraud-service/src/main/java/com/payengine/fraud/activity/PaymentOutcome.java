package com.payengine.fraud.activity;

import java.util.Optional;
import java.util.Set;

/** The confirmed ends of a payment. A payment under review or without a known outcome has none. */
public enum PaymentOutcome {
    COMPLETED,
    REJECTED,
    FAILED;

    /**
     * Refusals that say something about how the payer uses the account. This is a list of what
     * counts, so a reason that is added later counts only after someone has decided that. It
     * leaves out unavailable services, which are not the payer's doing, and PAYMENT_DECLINED:
     * a payment that this service blocked must not make the next one look worse.
     */
    private static final Set<String> QUALIFYING_REASONS = Set.of(
            "INSUFFICIENT_FUNDS",
            "ACCOUNT_NOT_FOUND",
            "LEDGER_ACCOUNT_NOT_FOUND",
            "ACCOUNT_FROZEN",
            "CURRENCY_MISMATCH",
            "BALANCE_LIMIT_EXCEEDED");

    /** @return nothing for events that do not end a payment, including all refund events */
    public static Optional<PaymentOutcome> ofEvent(String eventType) {
        return Optional.ofNullable(switch (eventType) {
            case "PAYMENT_COMPLETED" -> COMPLETED;
            case "PAYMENT_REJECTED" -> REJECTED;
            case "PAYMENT_FAILED" -> FAILED;
            default -> null;
        });
    }

    boolean isQualifyingFailure(String reasonCode) {
        return this != COMPLETED && reasonCode != null && QUALIFYING_REASONS.contains(reasonCode);
    }
}
