package com.payengine.payment.payment;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.payengine.payment.payment.PaymentTimelineRequest.Interval;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentTimelineRequestTest {

    private static final ZoneId CHICAGO = ZoneId.of("America/Chicago");

    @Test
    void daysBeginAtMidnightInTheGivenZone() {
        var request = new PaymentTimelineRequest(Instant.parse("2026-12-01T12:00:00Z"),
                Instant.parse("2026-12-03T06:00:00Z"), null, CHICAGO);

        assertThat(request.starts()).containsExactly(Instant.parse("2026-12-01T06:00:00Z"),
                Instant.parse("2026-12-02T06:00:00Z"));
    }

    @Test
    void daysFollowTheChangeToDaylightSavingTime() {
        var spring = new PaymentTimelineRequest(Instant.parse("2026-03-07T06:00:00Z"),
                Instant.parse("2026-03-10T05:00:00Z"), Interval.DAY, CHICAGO);
        var autumn = new PaymentTimelineRequest(Instant.parse("2026-10-31T05:00:00Z"),
                Instant.parse("2026-11-03T06:00:00Z"), Interval.DAY, CHICAGO);

        assertThat(lengths(spring)).containsExactly(24L, 23L);
        assertThat(lengths(autumn)).containsExactly(24L, 25L);
    }

    @Test
    void everyHourOfALongDayAppearsOnce() {
        var request = new PaymentTimelineRequest(Instant.parse("2026-11-01T05:00:00Z"),
                Instant.parse("2026-11-02T06:00:00Z"), Interval.HOUR, CHICAGO);

        assertThat(request.starts()).hasSize(25).doesNotHaveDuplicates().isSorted();
    }

    @Test
    void usesDaysInUtcByDefault() {
        var request = new PaymentTimelineRequest(Instant.parse("2026-12-01T23:59:59Z"),
                Instant.parse("2026-12-02T00:00:01Z"), null, null);

        assertThat(request.starts()).containsExactly(Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-12-02T00:00:00Z"));
    }

    @Test
    void refusesPeriodsThatAreReversedOrTooLong() {
        Instant from = Instant.parse("2026-01-01T00:00:00Z");

        assertThat(new PaymentTimelineRequest(from, from, null, null).isTo()).isFalse();
        assertThat(new PaymentTimelineRequest(from, from.plus(750, ChronoUnit.DAYS), null, null).isTo()).isTrue();
        assertThat(new PaymentTimelineRequest(from, from.plus(751, ChronoUnit.DAYS), null, null).isTo()).isFalse();
        assertThat(new PaymentTimelineRequest(from, from.plus(751, ChronoUnit.HOURS), Interval.HOUR, null).isTo())
                .isFalse();
        assertThat(new PaymentTimelineRequest(Instant.MIN, Instant.MAX, null, null).isTo()).isFalse();
    }

    private static List<Long> lengths(PaymentTimelineRequest request) {
        List<Instant> starts = request.starts();
        return List.of(Duration.between(starts.get(0), starts.get(1)).toHours(),
                Duration.between(starts.get(1), starts.get(2)).toHours());
    }
}
