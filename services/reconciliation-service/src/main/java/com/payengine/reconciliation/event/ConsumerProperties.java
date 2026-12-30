package com.payengine.reconciliation.event;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How failed events are retried.
 *
 * @param maxAttempts for unexpected errors, including the first attempt
 * @param maxDelay the consumer waits without polling, so this must stay well below the five
 * minutes after which Kafka gives its partitions to another consumer
 */
@Validated
@ConfigurationProperties("payengine.consumer")
record ConsumerProperties(
        @NotBlank String paymentGroup,
        @NotBlank String ledgerGroup,
        @Min(1) int maxAttempts,
        @NotNull @DurationMin(millis = 1) Duration initialDelay,
        @NotNull @DurationMin(millis = 1) @DurationMax(minutes = 2) Duration maxDelay) {
}
