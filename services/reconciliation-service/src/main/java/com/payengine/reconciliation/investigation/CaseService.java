package com.payengine.reconciliation.investigation;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import com.payengine.reconciliation.exception.ErrorCode;
import com.payengine.reconciliation.exception.ReconciliationException;
import com.payengine.reconciliation.finding.Finding;
import com.payengine.reconciliation.finding.FindingRegister;
import com.payengine.reconciliation.finding.FindingStatus;
import com.payengine.reconciliation.operation.OperatorActions;
import com.payengine.reconciliation.operation.OperatorActions.Recorded;
import com.payengine.reconciliation.operation.OperatorActions.Result;
import com.payengine.reconciliation.operation.OperatorCommand;
import com.payengine.reconciliation.source.SourceUnavailableException;
import com.payengine.reconciliation.verification.Judgement;
import com.payengine.reconciliation.verification.Outcome;
import com.payengine.reconciliation.verification.Verifier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What operators can do with a case. None of it changes a payment or the ledger, and none of
 * it can resolve a finding: a check only collects new evidence, which then speaks for itself.
 */
@Service
class CaseService {

    private final CaseRepository cases;

    private final CaseHistory history;

    private final FindingRegister findings;

    private final OperatorActions actions;

    private final Verifier verifier;

    private final TestRuns testRuns;

    private final Clock clock;

    CaseService(CaseRepository cases, CaseHistory history, FindingRegister findings, OperatorActions actions,
            Verifier verifier, TestRuns testRuns, Clock clock) {
        this.cases = cases;
        this.history = history;
        this.findings = findings;
        this.actions = actions;
        this.verifier = verifier;
        this.testRuns = testRuns;
        this.clock = clock;
    }

    /** @param version the version that the operator has seen */
    Recorded startInvestigation(OperatorCommand command, long version) {
        return perform(command, (found, now) -> {
            if (found.getVersion() != version) {
                return versionConflict();
            }
            if (found.getStatus().isClosed() || found.getStatus() == CaseStatus.INVESTIGATING) {
                return Result.refused(ErrorCode.CASE_STATUS_CONFLICT, "The case is " + found.getStatus() + ".");
            }
            CaseStatus previous = found.getStatus();
            found.moveTo(CaseStatus.INVESTIGATING, now);
            return record(found, previous, EntryType.INVESTIGATION_STARTED, command, command.reason(), now);
        });
    }

    Recorded addNote(OperatorCommand command) {
        return perform(command, (found, now) -> {
            found.touch(now);
            return record(found, found.getStatus(), EntryType.NOTE_ADDED, command, command.reason(), now);
        });
    }

    /**
     * Verifies the finding again. Whatever that proves is recorded by the verification itself,
     * as it would be during a run.
     */
    Recorded recheck(OperatorCommand command) {
        Optional<Recorded> earlier = actions.findEarlier(command);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        UUID findingId = findingOf(command.targetId());
        String result = verifyAgain(findingId);
        return perform(command, (found, now) -> {
            CaseStatus previous = found.getStatus();
            if (!previous.isClosed()) {
                found.moveTo(result != null ? CaseStatus.AWAITING_EVIDENCE
                        : previous == CaseStatus.AWAITING_EVIDENCE ? CaseStatus.INVESTIGATING : previous, now);
            }
            return record(found, previous, EntryType.RECHECKED, command, (result != null ? result
                    : found.getFinding().getStatus() == FindingStatus.RESOLVED ? "The difference is gone."
                    : "The difference is still there.") + " Reason: " + command.reason(), now);
        });
    }

    /**
     * Accepts a transfer or a reversal that no payment knows and that the ledger itself has
     * undone completely. The finding stays visible, and any change of the evidence reopens it.
     *
     * @param version the version that the operator has seen
     */
    Recorded acknowledge(OperatorCommand command, long version) {
        Optional<Recorded> earlier = actions.findEarlier(command);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        // The decision must be based on what is true now. If that is not what the operator has
        // seen, the version is different afterwards.
        String undecided = verifyAgain(findingOf(command.targetId()));
        return perform(command, (found, now) -> {
            if (undecided != null) {
                return Result.refused(ErrorCode.VERIFICATION_UNAVAILABLE, undecided);
            }
            if (found.getVersion() != version) {
                return versionConflict();
            }
            Finding finding = found.getFinding();
            if (found.getStatus().isClosed() || !finding.isAcknowledgeable()) {
                return Result.refused(ErrorCode.ACKNOWLEDGEMENT_NOT_ALLOWED, "Only an open finding about a "
                        + "transaction that the ledger has undone completely can be acknowledged.");
            }
            CaseStatus previous = found.getStatus();
            finding.acknowledge();
            found.close(CaseStatus.ACKNOWLEDGED_EXCEPTION, Resolution.NO_FINANCIAL_EFFECT, now);
            return record(found, previous, EntryType.ACKNOWLEDGED, command, command.reason(), now);
        });
    }

    /**
     * Accepts a transaction that only an event ever reported, because the report of a test run
     * proves that a test posted it. That neither service knows it is required, but proves nothing:
     * it is also what a lost posting would look like.
     *
     * @param version the version that the operator has seen
     */
    Recorded classifyAsTestArtifact(OperatorCommand command, long version, UUID testRunId) {
        Optional<Recorded> earlier = actions.findEarlier(command);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        Finding before = findings.find(findingOf(command.targetId())).orElseThrow();
        String undecided = verifyAgain(before.getId());
        boolean unknown = false;
        if (undecided == null && before.isInconclusiveTransaction()) {
            try {
                unknown = verifier.isUnknownToServices(before.getSubject().id());
            }
            catch (SourceUnavailableException ex) {
                undecided = noAnswer(ex);
            }
        }
        String refusal = undecided;
        boolean unknownToServices = unknown;
        return perform(command, (found, now) -> {
            if (refusal != null) {
                return Result.refused(ErrorCode.VERIFICATION_UNAVAILABLE, refusal);
            }
            if (found.getVersion() != version) {
                return versionConflict();
            }
            Finding finding = found.getFinding();
            if (!finding.isInconclusiveTransaction() || !unknownToServices) {
                return Result.refused(ErrorCode.CLASSIFICATION_NOT_ALLOWED, "Only a transaction that an event has "
                        + "reported, and that neither service knows, can be a test artifact.");
            }
            Optional<TestRunEvidence> evidence = testRuns.findNaming(finding.getSubject().id()).stream()
                    .filter(run -> run.testRunId().equals(testRunId) && run.matching()).findFirst();
            if (evidence.isEmpty()) {
                return Result.refused(ErrorCode.TEST_EVIDENCE_MISSING, "The report of this test run does not prove "
                        + "that a test has posted the transaction. The record stays inconclusive.");
            }
            CaseStatus previous = found.getStatus();
            finding.classifyAsTestArtifact(testRunId);
            found.close(CaseStatus.ACKNOWLEDGED_EXCEPTION, Resolution.VERIFIED_TEST_ARTIFACT, now);
            return record(found, previous, EntryType.CLASSIFIED_AS_TEST_ARTIFACT, command,
                    "%s Evidence: test run %s, report %s".formatted(command.reason(), testRunId,
                            evidence.get().reportSha256()), now);
        });
    }

    /** The registered test runs whose reports name the case's transaction. */
    @Transactional(readOnly = true)
    public List<TestRunEvidence> findTestRuns(UUID id) {
        return testRuns.findNaming(findings.find(findingOf(id)).orElseThrow().getSubject().id());
    }

    /** @return why nothing could be decided, or null if the finding reflects the current evidence */
    private String verifyAgain(UUID findingId) {
        try {
            Judgement judgement = verifier.verify(findings.find(findingId).orElseThrow().getSubject());
            return judgement.outcome() == Outcome.PENDING && judgement.recheckAt() != null
                    ? "The records are still changing." : null;
        }
        catch (SourceUnavailableException ex) {
            return noAnswer(ex);
        }
    }

    private static String noAnswer(SourceUnavailableException ex) {
        return ex.service() + " did not answer. This says nothing about the finding.";
    }

    private Recorded perform(OperatorCommand command, BiFunction<InvestigationCase, Instant, Result> effect) {
        UUID findingId = findingOf(command.targetId());
        return actions.perform(command, () -> {
            findings.findAndLock(findingId);
            return effect.apply(cases.findAndLockByFinding(findingId).orElseThrow(),
                    clock.instant().truncatedTo(ChronoUnit.MICROS));
        });
    }

    private Result record(InvestigationCase changed, CaseStatus previous, EntryType type, OperatorCommand command,
            String detail, Instant now) {
        cases.flush();
        history.add(changed, previous, type, command, detail, now);
        return Result.accepted(changed.getId());
    }

    private UUID findingOf(UUID caseId) {
        return cases.findFindingId(caseId).orElseThrow(() -> notFound(caseId));
    }

    private static Result versionConflict() {
        return Result.refused(ErrorCode.CASE_VERSION_CONFLICT,
                "The case has changed since you read it. Read it again before you decide.");
    }

    @Transactional(readOnly = true)
    public CaseResponse get(UUID id) {
        return CaseResponse.from(cases.findById(id).orElseThrow(() -> notFound(id)));
    }

    @Transactional(readOnly = true)
    public CasePageResponse search(CaseSearchRequest request) {
        return CasePageResponse.from(cases.findAll(request.toSpecification(), request.toPageable()));
    }

    @Transactional(readOnly = true)
    public List<CaseHistoryEntry> getHistory(UUID id) {
        findingOf(id);
        return history.findAll(id);
    }

    private static ReconciliationException notFound(UUID id) {
        return new ReconciliationException(ErrorCode.CASE_NOT_FOUND, "Case " + id + " was not found.");
    }
}
