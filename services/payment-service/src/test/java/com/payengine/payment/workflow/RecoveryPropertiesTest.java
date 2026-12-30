package com.payengine.payment.workflow;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryPropertiesTest {

    private final RecoveryProperties recovery = new RecoveryProperties(true, Duration.ofSeconds(5), 20, 10,
            Duration.ofSeconds(2), Duration.ofMinutes(5), Duration.ofSeconds(60), Duration.ofMinutes(2));

    @Test
    void doublesTheDelayUpToTheMaximum() {
        assertThat(recovery.delayAfter(0, 1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(recovery.delayAfter(1, 1)).isEqualTo(Duration.ofSeconds(4));
        assertThat(recovery.delayAfter(5, 1)).isEqualTo(Duration.ofSeconds(64));
        assertThat(recovery.delayAfter(8, 1)).isEqualTo(Duration.ofMinutes(5));
        assertThat(recovery.delayAfter(1_000, 1)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void spreadsRetriesOverTheSecondHalfOfTheDelay() {
        assertThat(recovery.delayAfter(1, 0)).isEqualTo(Duration.ofSeconds(2));
        assertThat(recovery.delayAfter(1, 0.5)).isEqualTo(Duration.ofSeconds(3));
    }
}
