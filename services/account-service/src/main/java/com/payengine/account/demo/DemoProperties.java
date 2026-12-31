package com.payengine.account.demo;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How demo workspaces are created and removed.
 *
 * @param idleTimeout         how long a workspace lasts when the visitor does nothing
 * @param lifetime            how long it lasts at most, including every reset
 * @param maxStored           includes workspaces that have ended and still have records
 * @param retention           how long the records of an ended workspace are kept
 * @param launchReplay        how long a repeated launch finds the workspace of the first one
 * @param provisioningTimeout after which an unfinished workspace is given up
 * @param leaseDuration       must be longer than one step of the preparation can take
 */
@Validated
@ConfigurationProperties("payengine.demo")
record DemoProperties(
        boolean enabled,
        @NotNull @DurationMin(minutes = 1) Duration idleTimeout,
        @NotNull @DurationMin(minutes = 1) Duration lifetime,
        @Min(1) int maxActive,
        @Min(1) int maxStored,
        @NotNull Duration retention,
        @NotNull Duration launchReplay,
        @NotNull Duration provisioningTimeout,
        @Min(1) int parallelProvisioning,
        @NotNull Duration pollInterval,
        @NotNull Duration retryDelay,
        @NotNull Duration cleanupRetryDelay,
        @NotNull Duration leaseDuration,
        @NotNull Duration connectTimeout,
        @NotNull Duration responseTimeout,
        @NotNull @Valid Services services) {

    record Services(@NotNull URI payment, @NotNull URI ledger, @NotNull URI fraud, @NotNull URI notification,
            @NotNull URI reconciliation) {
    }
}
