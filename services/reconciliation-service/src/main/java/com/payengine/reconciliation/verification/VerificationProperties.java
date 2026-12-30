package com.payengine.reconciliation.verification;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How single subjects are verified after an event.
 *
 * @param gracePeriod how long after its latest change a difference still counts as normal delay
 * @param batchSize the most subjects one instance verifies per poll
 * @param claimDuration must be longer than the calls of one verification
 * @param retryDelay before the next attempt if another service did not answer
 */
@Validated
@ConfigurationProperties("payengine.verification")
public record VerificationProperties(
        boolean enabled,
        @NotNull @DurationMin(seconds = 1) Duration gracePeriod,
        @NotNull Duration pollInterval,
        @Min(1) int batchSize,
        @NotNull Duration claimDuration,
        @NotNull Duration retryDelay) {
}
