package com.payengine.outbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How stored events are published.
 *
 * @param enabled whether this instance publishes; events are stored in any case
 * @param batchSize the most events that one instance publishes per poll
 * @param maxAttempts after this many attempts, an event that Kafka refuses is kept for an
 *     operator. Unavailability of Kafka is not limited by this
 * @param leaseDuration must be longer than one publication, which takes at most 15 seconds
 */
@ConfigurationProperties("payengine.outbox")
public record OutboxProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("1s") Duration pollInterval,
        @DefaultValue("100") int batchSize,
        @DefaultValue("10") int maxAttempts,
        @DefaultValue("1s") Duration initialDelay,
        @DefaultValue("30s") Duration maxDelay,
        @DefaultValue("60s") Duration leaseDuration) {

    public OutboxProperties {
        if (batchSize < 1 || maxAttempts < 1) {
            throw new IllegalArgumentException("The outbox batch size and attempts must be at least 1");
        }
        if (leaseDuration.compareTo(EventSender.LONGEST_SEND) <= 0) {
            throw new IllegalArgumentException("The outbox lease must be longer than "
                    + EventSender.LONGEST_SEND.toSeconds() + " seconds");
        }
    }

    /** Doubles with every attempt up to the maximum. The random part, from 0 to 1, spreads retries. */
    Duration delayAfter(int attempts, double random) {
        long factor = 1L << Math.min(attempts - 1, 20);
        long millis = Math.min(initialDelay.toMillis() * factor, maxDelay.toMillis());
        return Duration.ofMillis(millis / 2 + Math.round(millis / 2.0 * random));
    }
}
