package com.payengine.reconciliation.event;

import java.util.Arrays;

/** The topics this service listens to, each with its own dead-letter topic. */
enum Source {
    PAYMENT(Source.PAYMENT_TOPIC, "payengine.payment.events.v1.reconciliation.dlt"),
    LEDGER(Source.LEDGER_TOPIC, "payengine.ledger.events.v1.reconciliation.dlt");

    static final String PAYMENT_TOPIC = "payengine.payment.events.v1";

    static final String LEDGER_TOPIC = "payengine.ledger.events.v1";

    private final String topic;

    private final String deadLetterTopic;

    Source(String topic, String deadLetterTopic) {
        this.topic = topic;
        this.deadLetterTopic = deadLetterTopic;
    }

    static Source ofTopic(String topic) {
        return Arrays.stream(values()).filter(source -> source.topic.equals(topic)).findFirst().orElseThrow();
    }

    String deadLetterTopic() {
        return deadLetterTopic;
    }
}
