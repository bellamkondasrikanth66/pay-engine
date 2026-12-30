package com.payengine.notification.notification;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Calculates statistics with one query, so that all figures describe the same moment. */
@Service
class NotificationSummaryService {

    private static final OffsetDateTime EARLIEST = OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private static final OffsetDateTime LATEST = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);

    private final JdbcClient jdbc;

    NotificationSummaryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    NotificationSummaryResponse summarize(NotificationSummaryRequest request) {
        Map<NotificationType, Long> byType = new EnumMap<>(NotificationType.class);
        for (NotificationType type : NotificationType.values()) {
            byType.put(type, 0L);
        }
        long[] read = {0};
        jdbc.sql("""
                SELECT notification_type, COUNT(*) AS total, COUNT(read_at) AS read
                FROM notifications
                WHERE created_at >= :from AND created_at < :to
                  AND (CAST(:accountId AS UUID) IS NULL OR account_id = :accountId)
                GROUP BY notification_type
                """)
                .param("from", timeOr(request.from(), EARLIEST))
                .param("to", timeOr(request.to(), LATEST))
                .param("accountId", request.accountId(), java.sql.Types.OTHER)
                .query(row -> {
                    byType.put(NotificationType.valueOf(row.getString("notification_type")), row.getLong("total"));
                    read[0] += row.getLong("read");
                });
        long total = byType.values().stream().mapToLong(Long::longValue).sum();
        return new NotificationSummaryResponse(total, total - read[0], read[0], byType);
    }

    private static OffsetDateTime timeOr(Instant time, OffsetDateTime fallback) {
        return time == null ? fallback : time.atOffset(ZoneOffset.UTC);
    }
}
