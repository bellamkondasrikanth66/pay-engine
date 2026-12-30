package com.payengine.payment.workflow;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How unfinished work is retried.
 *
 * @param maxAttempts how often recovery may take up one payment or refund
 * @param settlementWindow after this time, a ledger request whose response was lost is
 *     assumed to have ended, one way or the other
 */
@Validated
@ConfigurationProperties("payengine.recovery")
public record RecoveryProperties(
        boolean enabled,
        @NotNull Duration pollInterval,
        @Min(1) int batchSize,
        @Min(1) int maxAttempts,
        @NotNull Duration initialDelay,
        @NotNull Duration maxDelay,
        @NotNull Duration leaseDuration,
        @NotNull Duration settlementWindow) {

    /**
     * Doubles with every attempt up to the maximum. The random part, from 0 to 1, spreads
     * payments that failed together over the second half of the delay.
     */
    Duration delayAfter(int attempts, double random) {
        // Beyond this, doubling would exceed any sensible maximum and eventually overflow.
        long factor = 1L << Math.min(attempts, 20);
        Duration delay = initialDelay.multipliedBy(factor);
        long millis = Math.min(delay.toMillis(), maxDelay.toMillis());
        return Duration.ofMillis(millis / 2 + Math.round(millis / 2.0 * random));
    }
}
