package com.payengine.outbox;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxPropertiesTest {

    private final OutboxProperties properties = with(Duration.ofSeconds(60));

    @Test
    void doublesTheDelayUpToTheMaximum() {
        assertThat(properties.delayAfter(1, 1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.delayAfter(4, 1)).isEqualTo(Duration.ofSeconds(8));
        assertThat(properties.delayAfter(1_000, 1)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void spreadsRetriesOverTheSecondHalfOfTheDelay() {
        assertThat(properties.delayAfter(4, 0)).isEqualTo(Duration.ofSeconds(4));
        assertThat(properties.delayAfter(4, 0.5)).isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void leaseMustOutliveOnePublication() {
        assertThatThrownBy(() -> with(Duration.ofSeconds(15))).isInstanceOf(IllegalArgumentException.class);
    }

    private static OutboxProperties with(Duration lease) {
        return new OutboxProperties(true, Duration.ofSeconds(1), 100, 10, Duration.ofSeconds(1),
                Duration.ofSeconds(30), lease);
    }
}
