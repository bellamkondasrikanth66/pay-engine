package com.payengine.notification.notification;

import java.util.Set;

import jakarta.validation.constraints.NotEmpty;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** @param channels each notification is stored once for each of them */
@Validated
@ConfigurationProperties("payengine.notifications")
record NotificationProperties(@NotEmpty Set<Channel> channels) {
}
