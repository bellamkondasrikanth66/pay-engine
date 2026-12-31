package com.payengine.account.wallet;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How new accounts get their wallets.
 *
 * @param batchSize     the most requests that one instance takes up per poll
 * @param leaseDuration must be longer than one call to the ledger service can take
 */
@Validated
@ConfigurationProperties("payengine.wallet-provisioning")
public record WalletProvisioningProperties(
        boolean enabled,
        @NotNull Duration pollInterval,
        @Min(1) int batchSize,
        @NotNull Duration initialDelay,
        @NotNull Duration maxDelay,
        @NotNull Duration leaseDuration) {

    /**
     * Doubles with every attempt up to the maximum. The random part, from 0 to 1, spreads accounts
     * that failed together over the second half of the delay.
     */
    Duration delayAfter(int attempt, double random) {
        // Beyond this, doubling would exceed any sensible maximum and eventually overflow.
        long factor = 1L << Math.min(attempt - 1, 20);
        long millis = Math.min(initialDelay.multipliedBy(factor).toMillis(), maxDelay.toMillis());
        return Duration.ofMillis(millis / 2 + Math.round(millis / 2.0 * random));
    }
}
