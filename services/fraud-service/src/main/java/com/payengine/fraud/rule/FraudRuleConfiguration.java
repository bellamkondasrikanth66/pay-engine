package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.time.Duration;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * The thresholds of one rule version. They are plain values, never expressions, and each kind
 * of rule accepts exactly the fields of its own record.
 */
public sealed interface FraudRuleConfiguration {

    /** Seven days, so that no rule has to look at an unlimited history. */
    int LONGEST_WINDOW_SECONDS = 604_800;

    /** @param minimumAmount the smallest amount that triggers the rule */
    record AmountThreshold(
            @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal minimumAmount)
            implements FraudRuleConfiguration {
    }

    /** @param maximumAttempts the largest number of attempts that is still normal */
    record AttemptLimit(
            @NotNull @Min(1) @Max(100_000) Integer maximumAttempts,
            @NotNull @Min(1) @Max(LONGEST_WINDOW_SECONDS) Integer windowSeconds) implements FraudRuleConfiguration {

        Duration window() {
            return Duration.ofSeconds(windowSeconds);
        }
    }

    /** @param maximumVolume the largest total that is still normal */
    record VolumeLimit(
            @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal maximumVolume,
            @NotNull @Min(1) @Max(LONGEST_WINDOW_SECONDS) Integer windowSeconds) implements FraudRuleConfiguration {

        Duration window() {
            return Duration.ofSeconds(windowSeconds);
        }
    }

    /** @param maximumBeneficiaries the largest number of different recipients that is still normal */
    record BeneficiaryLimit(
            @NotNull @Min(1) @Max(100_000) Integer maximumBeneficiaries,
            @NotNull @Min(1) @Max(LONGEST_WINDOW_SECONDS) Integer windowSeconds) implements FraudRuleConfiguration {

        Duration window() {
            return Duration.ofSeconds(windowSeconds);
        }
    }

    /** @param minimumFailures the smallest number of failures that triggers the rule */
    record FailureLimit(
            @NotNull @Min(1) @Max(100_000) Integer minimumFailures,
            @NotNull @Min(1) @Max(LONGEST_WINDOW_SECONDS) Integer windowSeconds) implements FraudRuleConfiguration {

        Duration window() {
            return Duration.ofSeconds(windowSeconds);
        }
    }
}
