package com.payengine.reconciliation.run;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How runs are carried out.
 *
 * @param pageSize how many records are read or judged before progress is saved
 * @param leaseDuration how long a run waits for a worker that stopped. Must be longer than
 * the verification of one record
 * @param retryDelay after a service was not available
 * @param maxAttempts how often a run tries to get past the same point
 * @param overlap how much an incremental run repeats, for records that were still being
 * committed when the previous one read them
 * @param incrementalInterval zero for no such runs
 * @param fullInterval zero for no such runs
 * @param minimumWorkspaceAge longer than the grace period, so that the first run of a new demo
 * workspace already verifies its records
 */
@Validated
@ConfigurationProperties("payengine.runs")
record RunProperties(
        boolean enabled,
        @NotNull Duration pollInterval,
        @Min(1) @Max(500) int pageSize,
        @NotNull @DurationMin(seconds = 1) Duration leaseDuration,
        @NotNull Duration retryDelay,
        @Min(1) int maxAttempts,
        @NotNull @DurationMin(seconds = 1) Duration overlap,
        @NotNull Duration incrementalInterval,
        @NotNull Duration fullInterval,
        @NotNull Duration minimumWorkspaceAge) {
}
