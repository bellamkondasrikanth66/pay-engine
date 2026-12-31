package com.payengine.payment.payment;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

/** The period to divide and how. */
record PaymentTimelineRequest(
        @NotNull @Schema(description = "Created at or after this time") Instant from,
        @NotNull @Schema(description = "Created before this time") Instant to,
        @Schema(defaultValue = "DAY") Interval interval,
        @Schema(defaultValue = "UTC", type = "string", example = "America/Chicago",
                description = "Decides when a day begins") ZoneId timeZone) {

    /** Two years of days, so that a year can be compared with the one before. */
    private static final int MAX_INTERVALS = 750;

    enum Interval {
        HOUR, DAY
    }

    PaymentTimelineRequest {
        interval = interval == null ? Interval.DAY : interval;
        timeZone = timeZone == null ? ZoneOffset.UTC : timeZone;
    }

    @AssertTrue(message = "must be after from, by at most " + MAX_INTERVALS + " intervals")
    @Schema(hidden = true)
    public boolean isTo() {
        if (from == null || to == null) {
            return true;
        }
        Duration longest = interval == Interval.HOUR ? Duration.ofHours(MAX_INTERVALS) : Duration.ofDays(MAX_INTERVALS);
        return to.isAfter(from) && Duration.between(from, to).compareTo(longest) <= 0;
    }

    /** When each interval begins. The first one can begin before the period does. */
    List<Instant> starts() {
        ZonedDateTime first = from.atZone(timeZone);
        // Calendar days and not steps of 24 hours, because a day can have 23 or 25 hours.
        Stream<ZonedDateTime> starts = interval == Interval.HOUR
                ? Stream.iterate(first.truncatedTo(ChronoUnit.HOURS), start -> start.plusHours(1))
                : Stream.iterate(first.toLocalDate(), date -> date.plusDays(1))
                        .map(date -> date.atStartOfDay(timeZone));
        return starts.map(ZonedDateTime::toInstant).takeWhile(start -> start.isBefore(to)).toList();
    }
}
