package com.payengine.fraud.event;

import com.payengine.fraud.activity.PaymentActivity;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds the outcome of a payment to its account's history at most once, however often Kafka
 * delivers the event. The record of the event and the outcome are committed together.
 *
 * <p>Attempts do not come from events. They were stored with the assessment, which happens
 * earlier and does not depend on Kafka.
 */
@Component
class PaymentEventHandler {

    private final ProcessedEvents processedEvents;

    private final PaymentActivity activity;

    PaymentEventHandler(ProcessedEvents processedEvents, PaymentActivity activity) {
        this.processedEvents = processedEvents;
        this.activity = activity;
    }

    /** @return false if the event had already been handled */
    @Transactional
    public boolean handle(PaymentEvent event) {
        if (!processedEvents.add(event.envelope())) {
            return false;
        }
        if (event.outcome() != null) {
            PaymentEvent.Details payment = event.details();
            // Uses the time of the outcome, so an event that arrives late lands in the past.
            activity.recordOutcome(payment.paymentId(), payment.sourceAccountId(), payment.destinationAccountId(),
                    payment.amountAsDecimal(), payment.currency(), event.outcome(), payment.reasonCode(),
                    event.envelope().occurredAt());
        }
        return true;
    }
}
