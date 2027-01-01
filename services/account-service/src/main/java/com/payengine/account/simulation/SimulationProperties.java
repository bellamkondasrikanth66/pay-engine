package com.payengine.account.simulation;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The limits of the Simulation Lab.
 *
 * @param enabled            whether new simulations can be started. Those that have begun are always finished
 * @param controlledFailures whether scenarios may ask for a failure. Otherwise they only have a recording
 * @param maxRunning         how many run at the same time, for all visitors together
 * @param maxRuns            how many one workspace can start
 * @param patience           how long a worker waits for a result before it lets the run wait without one
 * @param retryDelay         after which a waiting run is continued
 * @param preparationTimeout after which a run ends that could not even begin
 * @param timeout            after which a run ends without a proof
 * @param leaseDuration      must be longer than one call to another service can take
 */
@Validated
@ConfigurationProperties("payengine.simulations")
record SimulationProperties(
        boolean enabled,
        boolean controlledFailures,
        @Min(1) @Max(20) int maxRunning,
        @Min(1) @Max(1000) int maxRuns,
        @NotNull Duration pollInterval,
        @NotNull Duration patience,
        @NotNull Duration retryDelay,
        @NotNull Duration preparationTimeout,
        @NotNull Duration timeout,
        @NotNull Duration leaseDuration) {
}
