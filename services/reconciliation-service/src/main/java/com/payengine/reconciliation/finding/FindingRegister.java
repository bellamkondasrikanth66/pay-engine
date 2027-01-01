package com.payengine.reconciliation.finding;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.payengine.observability.Committed;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.verification.Discrepancy;
import com.payengine.reconciliation.verification.DiscrepancyType;
import com.payengine.reconciliation.verification.Judgement;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps one finding for each difference, however often it is verified. Callers must hold the
 * lock of the verified subject.
 */
@Component
public class FindingRegister {

    private static final Logger log = LoggerFactory.getLogger(FindingRegister.class);

    private static final Set<FindingStatus> OPEN = Set.of(FindingStatus.CONFIRMED, FindingStatus.ACKNOWLEDGED);

    private final FindingRepository findings;

    private final FindingListener listener;

    private final MeterRegistry metrics;

    FindingRegister(FindingRepository findings, FindingListener listener, MeterRegistry metrics) {
        this.findings = findings;
        this.listener = listener;
        this.metrics = metrics;
        // Registered at once, so that all of them are visible before the first finding.
        for (DiscrepancyType type : DiscrepancyType.values()) {
            confirmed(type);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasOpen(Subject subject) {
        return findings.existsBySubjectTypeAndSubjectIdAndStatusIn(subject.type(), subject.id(), OPEN);
    }

    @Transactional(readOnly = true)
    public Optional<Finding> find(UUID id) {
        return findings.findById(id);
    }

    /** Must come before any lock of the finding's case. Verifications lock them in the same order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Finding findAndLock(UUID id) {
        return findings.findAndLockById(id).orElseThrow();
    }

    /** Applies the complete result of a verification: whatever it no longer shows is resolved. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void update(Judgement judgement, Instant evidenceAt) {
        update(judgement, evidenceAt, true);
    }

    /** @param complete false if there may be differences that the judgement does not contain */
    @Transactional(propagation = Propagation.MANDATORY)
    public void update(Judgement judgement, Instant evidenceAt, boolean complete) {
        Subject subject = judgement.subject();
        List<Finding> known = findings.findAndLockBySubjectTypeAndSubjectIdOrderById(subject.type(), subject.id());
        for (Discrepancy discrepancy : judgement.confirmed()) {
            Optional<Finding> earlier = known.stream().filter(finding -> finding.isAbout(discrepancy)).findFirst();
            if (earlier.isPresent()) {
                applied(earlier.get(), earlier.get().confirm(discrepancy, judgement.evidence(), evidenceAt));
            }
            else {
                applied(findings.save(Finding.detect(subject, discrepancy, judgement.evidence(), evidenceAt)),
                        FindingChange.DETECTED);
            }
        }
        if (complete) {
            known.stream().filter(finding -> OPEN.contains(finding.getStatus()))
                    .filter(finding -> judgement.confirmed().stream().noneMatch(finding::isAbout))
                    // Something that is still changing proves neither one nor the other.
                    .filter(finding -> judgement.settling().stream().noneMatch(finding::isAbout))
                    .forEach(finding -> {
                        if (finding.getTestRunId() != null) {
                            finding.contradictTestArtifact(judgement.evidence(), evidenceAt);
                            applied(finding, FindingChange.CHANGED);
                            return;
                        }
                        finding.resolve(judgement.evidence(), evidenceAt);
                        applied(finding, FindingChange.RESOLVED);
                    });
        }
    }

    private void applied(Finding finding, FindingChange change) {
        if (change == FindingChange.UNCHANGED) {
            return;
        }
        listener.onChange(finding, change);
        if (change == FindingChange.DETECTED || change == FindingChange.REAPPEARED) {
            Committed.count(confirmed(finding.getFindingType())::increment);
        }
        log.atWarn().addKeyValue("findingId", finding.getId()).addKeyValue("type", finding.getFindingType())
                .addKeyValue("severity", finding.getSeverity()).addKeyValue("change", change)
                .addKeyValue("paymentId", finding.getPaymentId())
                .addKeyValue("ledgerTransactionId", finding.getLedgerTransactionId())
                .log("Finding updated");
    }

    private Counter confirmed(DiscrepancyType type) {
        return Counter.builder("payengine.reconciliation.discrepancies.confirmed")
                .description("Differences that were confirmed for the first time or again after they were resolved")
                .tag("type", type.name()).register(metrics);
    }
}
