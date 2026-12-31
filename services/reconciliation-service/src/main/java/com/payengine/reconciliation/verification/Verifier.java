package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.payengine.reconciliation.projection.EvidenceSource;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.reconciliation.source.LedgerIntegrity;
import com.payengine.reconciliation.source.LedgerServiceClient;
import com.payengine.reconciliation.source.PaymentServiceClient;
import com.payengine.reconciliation.source.RemoteEvidence;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies single payments and ledger transactions, and the ledger as a whole. Local copies
 * may show that everything fits together, but a difference counts only if the services
 * themselves confirm it twice. No database transaction is open while they are asked.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class Verifier {

    private static final int MAX_TRANSACTIONS_IN_EVIDENCE = 10;

    private final Projections projections;

    private final PaymentServiceClient paymentService;

    private final LedgerServiceClient ledgerService;

    private final VerificationStore store;

    private final VerificationProperties properties;

    private final Clock clock;

    Verifier(Projections projections, PaymentServiceClient paymentService, LedgerServiceClient ledgerService,
            VerificationStore store, VerificationProperties properties, Clock clock) {
        this.projections = projections;
        this.paymentService = paymentService;
        this.ledgerService = ledgerService;
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    /** What the rules say, and about which payment or transaction. */
    private record Examination(Subject judged, Comparison comparison, String evidence) {
    }

    /**
     * Verifies what an event reported. The local copies are enough only if both services have
     * reported the same thing. Nothing confirms a deposit or a rejected payment in this way, so
     * the services are asked, because an event alone does not prove that they still know it.
     *
     * @throws com.payengine.reconciliation.source.SourceUnavailableException if one did not answer
     */
    public Judgement check(Subject subject) {
        return check(subject, Set.of(Outcome.MATCHED));
    }

    /**
     * Verifies a record that its service has just returned. The services are asked again only if
     * the local copies do not fit together, are incomplete, or belong to an open finding.
     *
     * @throws com.payengine.reconciliation.source.SourceUnavailableException if one did not answer
     */
    public Judgement checkScanned(Subject subject) {
        return check(subject, Set.of(Outcome.MATCHED, Outcome.EXPECTED));
    }

    private Judgement check(Subject subject, Set<Outcome> sufficient) {
        if (subject.type() != Subject.Type.LEDGER) {
            Optional<Judgement> local = examine(subject, projections, true)
                    .filter(examination -> examination.comparison().discrepancies().isEmpty()
                            && sufficient.contains(examination.comparison().outcome()))
                    .map(examination -> Judgement.consistent(examination.judged(),
                            examination.comparison().outcome(), examination.evidence()));
            if (local.isPresent() && store.recordConsistentCopies(subject, local.get())) {
                return local.get().appliedTo(subject);
            }
        }
        return verify(subject);
    }

    /**
     * Asks the services and records the result, including everything it proves about earlier findings.
     *
     * @throws com.payengine.reconciliation.source.SourceUnavailableException if one did not
     * answer. Nothing is recorded then.
     */
    public Judgement verify(Subject subject) {
        Instant evidenceAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (subject.type() == Subject.Type.LEDGER) {
            LedgerIntegrity integrity = ledgerService.checkIntegrity();
            List<Discrepancy> found = LedgerRules.judge(integrity);
            Judgement judgement = new Judgement(subject,
                    found.isEmpty() ? Outcome.MATCHED : Outcome.DISCREPANCY, found, List.of(), null,
                    "The ledger's check of %d accounts and %d transactions".formatted(integrity.accountsChecked(),
                            integrity.transactionsChecked()));
            store.record(judgement, integrity, evidenceAt);
            return judgement;
        }
        RemoteEvidence services = new RemoteEvidence(paymentService, ledgerService);
        Examination first = examine(subject, services, false).orElseThrow();
        Judgement judgement;
        if (first.comparison().discrepancies().isEmpty()) {
            judgement = Judgement.consistent(first.judged(), first.comparison().outcome(), first.evidence());
        }
        else {
            // The two services were not asked at the same moment. If nothing changed in between,
            // both looks have the same result.
            Examination second = examine(subject, services, false).orElseThrow();
            judgement = second.judged().equals(first.judged()) && second.comparison().equals(first.comparison())
                    ? judge(second, evidenceAt)
                    : new Judgement(second.judged(), Outcome.PENDING, List.of(), Stream.concat(
                            first.comparison().discrepancies().stream(),
                            second.comparison().discrepancies().stream()).toList(),
                            evidenceAt.plus(properties.gracePeriod()), second.evidence());
        }
        store.record(subject, judgement, services.payments(), services.transactions(), evidenceAt);
        return judgement.appliedTo(subject);
    }

    /** Separates real differences from those that are so new that they may be normal delay. */
    private Judgement judge(Examination examination, Instant now) {
        List<Discrepancy> all = examination.comparison().discrepancies();
        Instant settledBefore = now.minus(properties.gracePeriod());
        List<Discrepancy> confirmed = all.stream().filter(item -> !item.since().isAfter(settledBefore)).toList();
        List<Discrepancy> settling = all.stream().filter(item -> item.since().isAfter(settledBefore)).toList();
        return new Judgement(examination.judged(),
                confirmed.isEmpty() ? Outcome.PENDING : Comparison.outcomeOf(confirmed), confirmed, settling,
                settling.stream().map(item -> item.since().plus(properties.gracePeriod()))
                        .max(Instant::compareTo).orElse(null),
                examination.evidence());
    }

    /**
     * @param copies whether the source may know less than the services, in which case nothing
     * is concluded from missing data
     */
    private Optional<Examination> examine(Subject subject, EvidenceSource source, boolean copies) {
        if (subject.type() == Subject.Type.PAYMENT) {
            Optional<PaymentSnapshot> payment = source.findPayment(subject.id());
            if (copies && !payment.map(PaymentSnapshot::isIdentifiable).orElse(false)) {
                return Optional.empty();
            }
            return Optional.of(payment.map(found -> examine(found, source))
                    .orElseGet(() -> vanished(subject, source)));
        }
        List<LedgerSnapshot> related = findWithRelatives(subject.id(), source);
        LedgerSnapshot transaction = related.stream().filter(item -> item.id().equals(subject.id())).findFirst()
                .orElse(null);
        if (transaction == null) {
            if (copies) {
                return Optional.empty();
            }
            // If a payment has recorded it, that is where it is missing.
            List<PaymentSnapshot> missing = source.findClaiming(List.of(), List.of(subject.id()));
            return Optional.of(missing.size() == 1 ? examine(missing.getFirst(), source)
                    : vanished(subject, source));
        }
        List<PaymentSnapshot> claiming = source.findClaiming(
                related.stream().map(LedgerSnapshot::referenceId).toList(),
                related.stream().map(LedgerSnapshot::id).toList());
        if (claiming.isEmpty()) {
            return Optional.of(new Examination(subject, LedgerRules.judgeUnclaimed(transaction, related),
                    describe(null, related)));
        }
        if (copies && !claiming.stream().allMatch(PaymentSnapshot::isIdentifiable)) {
            return Optional.empty();
        }
        return Optional.of(claiming.size() == 1 ? examine(claiming.getFirst(), source)
                : contradictory(subject, transaction, claiming));
    }

    private static Examination examine(PaymentSnapshot payment, EvidenceSource source) {
        List<LedgerSnapshot> postings = source.findRelated(payment.ledgerReferences(), payment.ledgerTransactions());
        return new Examination(Subject.payment(payment.id()), PaymentRules.compare(payment, postings),
                describe(payment, postings));
    }

    /** The transaction, everything that reverses it, and for a reversal also what it reverses. */
    private static List<LedgerSnapshot> findWithRelatives(UUID id, EvidenceSource source) {
        List<LedgerSnapshot> related = source.findRelated(List.of(), List.of(id));
        Optional<UUID> original = related.stream()
                .filter(item -> item.id().equals(id) && item.type() == TransactionType.REVERSAL
                        && item.reversalOf() != null)
                .map(LedgerSnapshot::reversalOf).findFirst();
        if (original.isEmpty()) {
            return related;
        }
        List<LedgerSnapshot> all = new ArrayList<>(related);
        source.findRelated(List.of(), List.of(original.get())).stream()
                .filter(item -> all.stream().noneMatch(known -> known.id().equals(item.id())))
                .forEach(all::add);
        return all;
    }

    /** The local copy is no evidence, but it says what the record was about. */
    private Examination vanished(Subject subject, EvidenceSource source) {
        Comparison comparison;
        if (subject.type() == Subject.Type.PAYMENT) {
            Optional<PaymentSnapshot> copy = projections.findPayment(subject.id());
            comparison = unclear(subject, "A payment that the payment service knows",
                    "The payment service does not know this payment, which an event or an earlier scan reported",
                    copy.map(PaymentSnapshot::amount).orElse(BigDecimal.ZERO),
                    copy.map(PaymentSnapshot::currency).orElse("USD"), null);
        }
        else {
            Optional<LedgerSnapshot> copy = projections.findTransaction(subject.id());
            comparison = unclear(subject, "A transaction that the ledger knows",
                    "The ledger does not know this " + copy.map(item -> item.type().name()).orElse("transaction")
                            + ", which an event or an earlier scan reported" + copy.map(item -> traces(item, source))
                                    .filter(traces -> !traces.isEmpty())
                                    .map(traces -> traces.stream().limit(MAX_TRANSACTIONS_IN_EVIDENCE)
                                            .collect(Collectors.joining(" and ", ", but it is related to ", "")))
                                    .orElse(""),
                    copy.map(LedgerSnapshot::amount).orElse(BigDecimal.ZERO),
                    copy.map(LedgerSnapshot::currency).orElse("USD"), subject.id());
        }
        return new Examination(subject, comparison, "The answer of the service that owns the record");
    }

    /** Whatever the services know about the reference or the ID of a transaction. */
    private static List<String> traces(LedgerSnapshot copy, EvidenceSource source) {
        return Stream.concat(
                source.findRelated(List.of(copy.referenceId()), List.of(copy.id())).stream()
                        .map(found -> "transaction " + found.id()),
                source.findClaiming(List.of(copy.referenceId()), List.of(copy.id())).stream()
                        .map(found -> "payment " + found.id())).toList();
    }

    /**
     * Asks both services whether they know anything about a transaction that was only reported by an
     * event: its ID, its reference, a reversal of it, or a payment or refund that claims it.
     *
     * @throws com.payengine.reconciliation.source.SourceUnavailableException if one did not answer
     */
    public boolean isUnknownToServices(UUID transaction) {
        return traces(projections.findTransaction(transaction).orElseThrow(),
                new RemoteEvidence(paymentService, ledgerService)).isEmpty();
    }

    private static Examination contradictory(Subject subject, LedgerSnapshot transaction,
            List<PaymentSnapshot> claiming) {
        return new Examination(subject, unclear(subject, "At most one payment for each transaction",
                claiming.size() + " payments claim transaction " + transaction.id(), transaction.amount(),
                transaction.currency(), transaction.id()), claiming.stream().limit(MAX_TRANSACTIONS_IN_EVIDENCE)
                        .map(payment -> payment.id().toString()).collect(Collectors.joining(", ", "Payments ", "")));
    }

    private static Comparison unclear(Subject subject, String expected, String observed, BigDecimal amount,
            String currency, UUID transaction) {
        DiscrepancyType type = DiscrepancyType.UNKNOWN_OR_INCONCLUSIVE;
        return Comparison.of(Outcome.INCONCLUSIVE, List.of(new Discrepancy(type, subject.id(), type.severity(),
                subject.type() == Subject.Type.PAYMENT ? subject.id() : null, null, null, transaction, expected,
                observed, amount, currency, subject.id(), false, Instant.EPOCH)));
    }

    private static String describe(PaymentSnapshot payment, List<LedgerSnapshot> postings) {
        String transactions = postings.isEmpty() ? "no ledger transactions"
                : postings.stream().limit(MAX_TRANSACTIONS_IN_EVIDENCE).map(posting -> posting.id().toString())
                        .collect(Collectors.joining(", ", "ledger transactions ", ""));
        return payment == null ? "No payment; " + transactions
                : "Payment %s, %s at event %d, changed at %s; %s".formatted(payment.id(), payment.status(),
                        payment.eventSequence(), payment.updatedAt(), transactions);
    }
}
