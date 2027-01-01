package com.payengine.outbox;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import com.payengine.outbox.EventSender.NotAcknowledgedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes stored events at least once. Several instances can run at the same time, because
 * each event is leased to one of them.
 *
 * <p>If this process stops after Kafka acknowledged an event and before that is stored, the
 * event is published again with the same ID. Consumers must recognise it.
 */
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxStore store;

    private final EventSender sender;

    private final OutboxProperties properties;

    private final OutboxMetrics metrics;

    OutboxPublisher(OutboxStore store, EventSender sender, OutboxProperties properties, OutboxMetrics metrics) {
        this.store = store;
        this.sender = sender;
        this.properties = properties;
        this.metrics = metrics;
    }

    /** Returns how many events Kafka acknowledged. */
    public int publishDueEvents() {
        int published = 0;
        for (int i = 0; i < properties.batchSize(); i++) {
            // One at a time, so that a lease never runs out while its event waits in a queue.
            Optional<OutboxEvent> claimed = store.claimNext();
            if (claimed.isEmpty()) {
                break;
            }
            OutboxEvent event = claimed.get();
            if (event.attemptCount() > 1) {
                metrics.retried();
            }
            long start = System.nanoTime();
            try {
                sender.send(event);
            }
            catch (NotAcknowledgedException ex) {
                metrics.failed();
                keep(event, ex);
                if (ex.isRefusal()) {
                    continue;
                }
                // Kafka is probably unavailable. The next poll tries another event.
                break;
            }
            finally {
                metrics.took(Duration.ofNanos(System.nanoTime() - start));
            }
            published++;
            metrics.published();
            if (!store.markPublished(event)) {
                logStale(event);
            }
        }
        return published;
    }

    private void keep(OutboxEvent event, NotAcknowledgedException ex) {
        boolean giveUp = ex.isRefusal() && event.attemptCount() >= properties.maxAttempts();
        boolean stored = giveUp
                ? store.markFailed(event, ex.describe())
                : store.scheduleRetry(event, properties.delayAfter(event.attemptCount(),
                        ThreadLocalRandom.current().nextDouble()), ex.describe());
        if (!stored) {
            logStale(event);
            return;
        }
        (giveUp ? log.atError() : log.atWarn())
                .addKeyValue("eventId", event.id())
                .addKeyValue("eventType", event.eventType())
                .addKeyValue("attempt", event.attemptCount())
                .addKeyValue("error", ex.describe())
                .log(giveUp ? "Event needs an operator and blocks later events of its aggregate"
                        : "Event was not published and will be retried");
    }

    private static void logStale(OutboxEvent event) {
        log.atWarn().addKeyValue("eventId", event.id()).log("Another publisher took over this event");
    }
}
