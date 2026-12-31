package com.payengine.reconciliation.investigation;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.payengine.reconciliation.finding.Finding;
import com.payengine.reconciliation.finding.FindingChange;
import com.payengine.reconciliation.finding.FindingListener;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Opens, resolves and reopens cases as the evidence demands. */
@Component
class CaseBook implements FindingListener {

    private final CaseRepository cases;

    private final CaseHistory history;

    private final Clock clock;

    CaseBook(CaseRepository cases, CaseHistory history, MeterRegistry metrics, Clock clock) {
        this.cases = cases;
        this.history = history;
        this.clock = clock;
        Gauge.builder("payengine.reconciliation.cases.open", cases,
                        repository -> WorkspaceContext.acrossAll(repository::countOpen))
                .description("Cases that are neither resolved nor acknowledged").register(metrics);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void onChange(Finding finding, FindingChange change) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (change == FindingChange.DETECTED) {
            InvestigationCase opened = cases.saveAndFlush(new InvestigationCase(finding, now));
            history.add(opened, null, EntryType.OPENED, null, describe(finding), now);
            return;
        }
        InvestigationCase existing = cases.findAndLockByFinding(finding.getId()).orElseThrow();
        CaseStatus previous = existing.getStatus();
        EntryType entry;
        if (change == FindingChange.RESOLVED) {
            existing.close(CaseStatus.RESOLVED, Resolution.EVIDENCE_CONSISTENT, now);
            entry = EntryType.RESOLVED;
        }
        else if (previous.isClosed()) {
            // It came back, or it is no longer what an operator acknowledged.
            existing.touch(now);
            existing.reopen(now);
            entry = EntryType.REOPENED;
        }
        else {
            existing.touch(now);
            entry = EntryType.EVIDENCE_CHANGED;
        }
        cases.flush();
        history.add(existing, previous, entry, null,
                change == FindingChange.RESOLVED ? "The difference is gone. " + shorten(finding.getEvidence())
                        : describe(finding), now);
    }

    private static String describe(Finding finding) {
        return shorten(finding.getFindingType() + ": " + finding.getObservedValue());
    }

    private static String shorten(String text) {
        return text.length() <= 450 ? text : text.substring(0, 450) + "...";
    }
}
