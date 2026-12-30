package com.payengine.reconciliation.investigation;

import java.time.Instant;
import java.util.UUID;

import com.payengine.reconciliation.finding.Finding;
import com.payengine.reconciliation.verification.Severity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.Generated;

/** How people deal with one finding. Closing it always depends on the finding's evidence. */
@Entity
@Table(name = "investigation_cases")
class InvestigationCase {

    @Id
    private UUID id;

    /** Assigned by the database. */
    @Generated
    @Column(insertable = false, updatable = false)
    private String caseReference;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "finding_id", updatable = false)
    private Finding finding;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CaseStatus status;

    @Enumerated(EnumType.STRING)
    private Resolution resolution;

    @Column(nullable = false)
    private int timesReopened;

    @Column(nullable = false, updatable = false)
    private Instant openedAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant closedAt;

    /** Lets an operator decide only about the state that they have seen. */
    @Version
    private long version;

    protected InvestigationCase() {
    }

    InvestigationCase(Finding finding, Instant now) {
        this.id = UUID.randomUUID();
        this.finding = finding;
        this.severity = finding.getSeverity();
        this.status = CaseStatus.OPEN;
        this.openedAt = now;
        this.updatedAt = now;
    }

    void moveTo(CaseStatus newStatus, Instant now) {
        status = newStatus;
        resolution = null;
        closedAt = null;
        updatedAt = now;
    }

    void close(CaseStatus newStatus, Resolution newResolution, Instant now) {
        status = newStatus;
        resolution = newResolution;
        closedAt = now;
        updatedAt = now;
    }

    void reopen(Instant now) {
        moveTo(CaseStatus.OPEN, now);
        timesReopened++;
    }

    /** Also makes earlier copies of this case outdated. */
    void touch(Instant now) {
        severity = finding.getSeverity();
        updatedAt = now;
    }

    UUID getId() {
        return id;
    }

    String getCaseReference() {
        return caseReference;
    }

    Finding getFinding() {
        return finding;
    }

    Severity getSeverity() {
        return severity;
    }

    CaseStatus getStatus() {
        return status;
    }

    Resolution getResolution() {
        return resolution;
    }

    int getTimesReopened() {
        return timesReopened;
    }

    Instant getOpenedAt() {
        return openedAt;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }

    Instant getClosedAt() {
        return closedAt;
    }

    long getVersion() {
        return version;
    }
}
