package com.payengine.payment.review;

import java.time.Duration;

import org.hibernate.validator.constraints.time.DurationMin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** @param approvalValidity how long after an approval a payment may be sent for the first time */
@Validated
@ConfigurationProperties("payengine.review")
public record ReviewProperties(@DurationMin(seconds = 1) Duration approvalValidity) {
}
