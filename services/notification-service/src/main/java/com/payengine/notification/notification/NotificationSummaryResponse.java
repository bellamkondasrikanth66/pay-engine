package com.payengine.notification.notification;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param byType contains every type, so clients need no special case for zero */
record NotificationSummaryResponse(
        long total,
        long unread,
        long read,
        @Schema(description = "Number of notifications of each type, including types without any")
        Map<NotificationType, Long> byType) {
}
