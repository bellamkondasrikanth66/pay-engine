package com.payengine.fraud.rule;

import java.time.Duration;

/**
 * A figure about the paying account's recent past that a rule needs. Rules only describe it,
 * so that everything needed for one assessment can be read at once.
 *
 * <p>The window ends now and starts right after {@code now - window}: something that happened
 * exactly that long ago is no longer in it. The payment being assessed is never included.
 */
public record ActivityQuery(Metric metric, Duration window) {

    public enum Metric {
        /** Payments that were assessed, whatever became of them. */
        ATTEMPTS,
        /** The sum of the amounts of those payments. */
        ATTEMPTED_VOLUME,
        /** Different recipients of those payments, not counting the current payment's recipient. */
        OTHER_BENEFICIARIES,
        /** Payments that ended with a refusal that says something about the payer. */
        QUALIFYING_FAILURES
    }
}
