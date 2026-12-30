package com.payengine.reconciliation.event;

import java.util.UUID;

import com.payengine.reconciliation.event.EventReader.Event;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.VerificationQueue;
import com.payengine.reconciliation.verification.VerificationProperties;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Updates the projections at most once per event, however often Kafka delivers it. The record
 * of the event, the projection and the planned verification are committed together.
 *
 * <p>An event never leads to a finding directly. The two topics have no common order, so a
 * missing counterpart only means that nothing is known about it yet.
 */
@Component
class EventHandler {

    private final ProcessedEvents processedEvents;

    private final Projections projections;

    private final VerificationQueue queue;

    private final VerificationProperties properties;

    EventHandler(ProcessedEvents processedEvents, Projections projections, VerificationQueue queue,
            VerificationProperties properties) {
        this.processedEvents = processedEvents;
        this.projections = projections;
        this.queue = queue;
        this.properties = properties;
    }

    /** @return false if the event had already been handled */
    @Transactional
    public boolean handlePaymentEvent(Event<PaymentSnapshot> event) {
        if (!processedEvents.add(Source.PAYMENT, event.envelope())) {
            return false;
        }
        if (event.content() != null) {
            projections.saveFromEvent(event.content());
            plan(Subject.payment(event.content().id()), event);
        }
        return true;
    }

    /** @return false if the event had already been handled */
    @Transactional
    public boolean handleLedgerEvent(Event<LedgerSnapshot> event) {
        if (!processedEvents.add(Source.LEDGER, event.envelope())) {
            return false;
        }
        if (event.content() != null) {
            UUID eventId = event.envelope().eventId();
            projections.saveFromEvent(event.content(), eventId);
            plan(Subject.transaction(event.content().id()), event);
        }
        return true;
    }

    private void plan(Subject subject, Event<?> event) {
        queue.add(subject, event.envelope().occurredAt().plus(properties.gracePeriod()));
    }
}
