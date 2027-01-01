package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.simulation.LabServices.Notice;
import com.payengine.account.simulation.LabServices.PublishedEvent;
import com.payengine.account.simulation.PaymentRun.Support;
import com.payengine.account.simulation.SimulationDefinition.Category;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(8)
class DelayedNotification implements Simulation {

    /** A little less than the payment service uses, because the two times come from different clocks. */
    private static final Duration MIN_DELAY = Duration.ofSeconds(4);

    private static final SimulationDefinition DEFINITION = new SimulationDefinition(
            "delayed-notification", "Delayed Notification",
            "A payment is complete at once, while the message about it arrives several seconds later.",
            Category.FAILURE_RECOVERY, "Transactional outbox and eventual consistency",
            ExecutionType.CONTROLLED_FAILURE,
            List.of("Payment Service", "Ledger Service", "Kafka", "Notification Service"),
            new BigDecimal("500.00"), new BigDecimal("100.00"), 1, 1,
            List.of("The payment completes without waiting", "The event is stored together with the payment",
                    "The event is published later", "Each account gets exactly one notification"),
            Duration.ofMillis(6500));

    private final Support support;

    DelayedNotification(Support support) {
        this.support = support;
    }

    @Override
    public SimulationDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void run(Execution run) {
        PaymentRun payments = PaymentRun.prepare(run, support);
        UUID id = payments.pay(ControlledFailure.NOTIFICATION_DELAYED);
        PaymentRecord payment = payments.awaitSettled(id);
        payments.capture(PaymentRun.FINAL);
        int early = run.once("early-notifications", Integer.class, () -> notifications(run, payments, id).size(),
                count -> SimulationStep.now("Notifications checked", count == 0
                        ? "The payment is complete, and nobody has been notified yet" : count + " found"));
        List<Notice> notices = run.await("the delayed event to be published and delivered", () -> {
            event(run, id).ifPresent(event -> show(run, event));
            return Optional.of(notifications(run, payments, id)).filter(found -> found.size() >= 2);
        });
        // The notifications can arrive between the two questions above.
        Optional<PublishedEvent> event = event(run, id);
        event.ifPresent(found -> show(run, found));
        notices.stream().map(Notice::at).max(Instant::compareTo).ifPresent(at -> run.observe("notified",
                new SimulationStep("Notifications created", "One for the payer and one for the receiver",
                        "Notification Service", at)));

        run.enter(SimulationStatus.VERIFYING);
        List<LedgerRecord> ledger = payments.readLedger();
        Duration waited = event.filter(found -> found.publishedAt() != null)
                .map(found -> Duration.between(found.storedAt(), found.publishedAt())).orElse(null);
        run.expect()
                .text("Status of the payment", "COMPLETED", payment.status())
                .count("Transfers in the ledger", 1, PaymentRun.count(ledger, "TRANSFER"))
                .count("Notifications when the payment was complete", 0, (long) early)
                .holds("Time until the event was published", "More than " + MIN_DELAY.toSeconds() + " seconds",
                        waited == null ? null : waited.compareTo(MIN_DELAY) > 0,
                        waited == null ? null : "%.1f seconds".formatted(waited.toMillis() / 1000.0))
                .count("Notifications for the payer", 1, count(notices, "PAYMENT_COMPLETED"))
                .count("Notifications for the receiver", 1, count(notices, "PAYMENT_RECEIVED"))
                .count("Notifications in total", 2, (long) notices.size());
    }

    private List<Notice> notifications(Execution run, PaymentRun payments, UUID payment) {
        return run.inLab(() -> List.of(payments.accounts().source(), payments.accounts().destination()).stream()
                .flatMap(party -> support.services().notifications(party.accountId(), payment).stream()).toList());
    }

    private Optional<PublishedEvent> event(Execution run, UUID payment) {
        return run.inLab(() -> support.services().events(payment)).stream()
                .filter(event -> event.type().equals("PAYMENT_COMPLETED")).findFirst();
    }

    private static void show(Execution run, PublishedEvent event) {
        run.observe("event-stored", new SimulationStep("Event stored in the outbox",
                "In the same transaction as the completed payment", "Payment Service", event.storedAt()));
        if (event.publishedAt() != null) {
            run.observe("event-published", new SimulationStep("Event published", "Kafka has confirmed it",
                    "Payment Service", event.publishedAt()));
        }
    }

    private static long count(List<Notice> notices, String type) {
        return notices.stream().filter(notice -> notice.type().equals(type)).count();
    }
}
