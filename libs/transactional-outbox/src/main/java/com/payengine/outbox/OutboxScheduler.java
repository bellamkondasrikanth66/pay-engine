package com.payengine.outbox;

import org.springframework.scheduling.annotation.Scheduled;

class OutboxScheduler {

    private final OutboxPublisher publisher;

    OutboxScheduler(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${payengine.outbox.poll-interval:1s}")
    void poll() {
        publisher.publishDueEvents();
    }
}
