package com.payengine.reconciliation.finding;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.verification.Discrepancy;
import com.payengine.reconciliation.verification.DiscrepancyType;
import com.payengine.reconciliation.verification.Severity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** A confirmed difference and its latest state. Its status follows the evidence alone. */
@Entity
@Table(name = "reconciliation_findings")
public class Finding {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private DiscrepancyType findingType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Subject.Type subjectType;

    @Column(nullable = false, updatable = false)
    private UUID subjectId;

    @Column(nullable = false, updatable = false)
    private UUID itemId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FindingStatus status;

    /** Derived by the database, so that queries and responses can never disagree about it. */
    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Enumerated(EnumType.STRING)
    @Column(insertable = false, updatable = false)
    private FindingCategory category;

    private UUID paymentId;

    private String paymentReference;

    private UUID refundId;

    private UUID ledgerTransactionId;

    @Column(nullable = false)
    private String expectedValue;

    @Column(nullable = false)
    private String observedValue;

    @Column(nullable = false)
    private String evidence;

    @Column(nullable = false)
    private BigDecimal amount;

    @Column(nullable = false)
    private String currency;

    @Column(nullable = false)
    private UUID rootId;

    @Column(nullable = false)
    private boolean reversedExactly;

    /** The test run that posted it. Set only while it is acknowledged for this reason. */
    private UUID testRunId;

    @Column(nullable = false)
    private int occurrences;

    @Column(nullable = false, updatable = false)
    private Instant firstDetectedAt;

    @Column(nullable = false)
    private Instant lastDetectedAt;

    @Column(nullable = false)
    private Instant lastVerifiedAt;

    private Instant resolvedAt;

    @Version
    private long version;

    protected Finding() {
    }

    static Finding detect(Subject subject, Discrepancy discrepancy, String evidence, Instant now) {
        Finding finding = new Finding();
        finding.id = UUID.randomUUID();
        finding.findingType = discrepancy.type();
        finding.subjectType = subject.type();
        finding.subjectId = subject.id();
        finding.itemId = discrepancy.itemId();
        finding.firstDetectedAt = now;
        finding.occurrences = 1;
        finding.describe(discrepancy);
        finding.confirmedAt(evidence, now);
        finding.status = FindingStatus.CONFIRMED;
        return finding;
    }

    boolean isAbout(Discrepancy discrepancy) {
        return findingType == discrepancy.type() && itemId.equals(discrepancy.itemId());
    }

    /**
     * The services still show the difference. An acknowledgement holds only for exactly what
     * was acknowledged.
     */
    FindingChange confirm(Discrepancy discrepancy, String newEvidence, Instant now) {
        FindingChange change = status == FindingStatus.RESOLVED ? FindingChange.REAPPEARED
                : isDescribedBy(discrepancy) ? FindingChange.UNCHANGED : FindingChange.CHANGED;
        describe(discrepancy);
        confirmedAt(newEvidence, now);
        if (change != FindingChange.UNCHANGED) {
            status = FindingStatus.CONFIRMED;
            testRunId = null;
            resolvedAt = null;
        }
        if (change == FindingChange.REAPPEARED) {
            occurrences++;
        }
        return change;
    }

    /** The services were asked and no longer show the difference. */
    void resolve(String newEvidence, Instant now) {
        status = FindingStatus.RESOLVED;
        evidence = newEvidence;
        lastVerifiedAt = now;
        resolvedAt = now;
    }

    /**
     * The services know a record that was classified as a test artifact. That was wrong, so it
     * needs a person again, even if everything fits together now.
     */
    void contradictTestArtifact(String newEvidence, Instant now) {
        status = FindingStatus.CONFIRMED;
        testRunId = null;
        severity = Severity.HIGH;
        expectedValue = "A transaction of an automated test, which the services do not know";
        observedValue = "The services know this transaction or its payment, although it was classified as a "
                + "test artifact";
        confirmedAt(newEvidence, now);
    }

    /**
     * Only an operator does this, and only for a transfer or reversal that the ledger itself
     * has undone completely.
     */
    public void acknowledge() {
        if (!isAcknowledgeable()) {
            throw new IllegalStateException("Finding " + id + " cannot be acknowledged");
        }
        status = FindingStatus.ACKNOWLEDGED;
    }

    public boolean isAcknowledgeable() {
        return status == FindingStatus.CONFIRMED && reversedExactly;
    }

    /** Only an operator does this. The database requires that the test run names this transaction. */
    public void classifyAsTestArtifact(UUID testRun) {
        if (!isInconclusiveTransaction()) {
            throw new IllegalStateException("Finding " + id + " cannot be a test artifact");
        }
        status = FindingStatus.ACKNOWLEDGED;
        testRunId = testRun;
    }

    /** Whether it is about a ledger transaction whose evidence is missing or contradicts itself. */
    public boolean isInconclusiveTransaction() {
        return status == FindingStatus.CONFIRMED && findingType == DiscrepancyType.UNKNOWN_OR_INCONCLUSIVE
                && subjectType == Subject.Type.LEDGER_TRANSACTION;
    }

    private void confirmedAt(String newEvidence, Instant now) {
        evidence = newEvidence;
        lastDetectedAt = now;
        lastVerifiedAt = now;
    }

    private boolean isDescribedBy(Discrepancy discrepancy) {
        return severity == discrepancy.severity() && expectedValue.equals(discrepancy.expected())
                && observedValue.equals(discrepancy.observed()) && amount.compareTo(discrepancy.amount()) == 0
                && currency.equals(discrepancy.currency()) && reversedExactly == discrepancy.reversedExactly();
    }

    private void describe(Discrepancy discrepancy) {
        severity = discrepancy.severity();
        paymentId = discrepancy.paymentId();
        paymentReference = discrepancy.paymentReference();
        refundId = discrepancy.refundId();
        ledgerTransactionId = discrepancy.ledgerTransactionId();
        expectedValue = discrepancy.expected();
        observedValue = discrepancy.observed();
        amount = discrepancy.amount();
        currency = discrepancy.currency();
        rootId = discrepancy.rootId();
        reversedExactly = discrepancy.reversedExactly();
    }

    public UUID getId() {
        return id;
    }

    public DiscrepancyType getFindingType() {
        return findingType;
    }

    public Subject getSubject() {
        return new Subject(subjectType, subjectId);
    }

    public Severity getSeverity() {
        return severity;
    }

    public FindingStatus getStatus() {
        return status;
    }

    public FindingCategory getCategory() {
        return category;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public String getPaymentReference() {
        return paymentReference;
    }

    public UUID getRefundId() {
        return refundId;
    }

    public UUID getLedgerTransactionId() {
        return ledgerTransactionId;
    }

    public String getExpectedValue() {
        return expectedValue;
    }

    public String getObservedValue() {
        return observedValue;
    }

    public String getEvidence() {
        return evidence;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public UUID getTestRunId() {
        return testRunId;
    }

    public int getOccurrences() {
        return occurrences;
    }

    public Instant getFirstDetectedAt() {
        return firstDetectedAt;
    }

    public Instant getLastDetectedAt() {
        return lastDetectedAt;
    }

    public Instant getLastVerifiedAt() {
        return lastVerifiedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }
}
