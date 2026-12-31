package com.payengine.reconciliation.investigation;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.reconciliation.support.Concurrently;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.ReconciliationTestClient.Response;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.reconciliation.support.TestReport;
import com.payengine.reconciliation.verification.Outcome;
import com.payengine.reconciliation.verification.Verifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.payengine.reconciliation.support.ReconciliationTestClient.asOperator;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Only the report of a test run can prove that a transaction is a test artifact. */
@IntegrationTest
class TestArtifactIT {

    private static final String REASON = "Published by a restarted test instance";

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private Verifier verifier;

    @Autowired
    private Projections projections;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private Instant longAgo;

    /** A deposit that an event has reported and that the ledger does not know. */
    private LedgerSnapshot artifact;

    private UUID eventId;

    private String caseId;

    @BeforeEach
    void reset() {
        sources.reset();
        database.clear();
        longAgo = clock.instant().minus(Duration.ofDays(1));
        eventId = UUID.randomUUID();
        artifact = TestPayment.deposit("100.00", longAgo);
        projections.saveFromEvent(artifact, eventId);
        caseId = openCase(artifact);
    }

    @Test
    void artifactNamedByATestReportIsClassifiedAndStaysVisible() {
        UUID testRun = register(TestPayment.deposit("7.00", longAgo), artifact);
        String finding = api.read("/cases/{id}", caseId).get("$.finding.id");

        Response evidence = api.read("/cases/{id}/test-runs", caseId).assertStatus(200);
        assertThat(evidence.<List<String>>get("$[*].testRunId")).containsExactly(testRun.toString());
        assertThat(evidence.<Boolean>get("$[0].matching")).isTrue();
        assertThat(evidence.<String>get("$[0].testClass")).isEqualTo("com.payengine.ledger.posting.IdempotencyIT");
        assertThat(evidence.<String>get("$[0].sourceCommit")).isEqualTo(TestReport.COMMIT);
        assertThat(evidence.<String>get("$[0].registeredBy")).isEqualTo("test-owner");

        Response classified = classify(testRun).assertStatus(200);

        assertThat(classified.<String>get("$.status")).isEqualTo("ACKNOWLEDGED_EXCEPTION");
        assertThat(classified.<String>get("$.resolution")).isEqualTo("VERIFIED_TEST_ARTIFACT");
        assertThat(classified.<String>get("$.finding.id")).isEqualTo(finding);
        assertThat(classified.<String>get("$.finding.type")).isEqualTo("UNKNOWN_OR_INCONCLUSIVE");
        assertThat(classified.<String>get("$.finding.category")).isEqualTo("VERIFIED_TEST_ARTIFACT");
        assertThat(classified.<String>get("$.finding.testRunId")).isEqualTo(testRun.toString());
        assertThat(api.read("/cases/{id}/history", caseId).<String>get("$[1].detail"))
                .startsWith(REASON + " Evidence: test run " + testRun + ", report ");
        assertThat(history()).containsExactly("OPENED null OPEN null",
                "CLASSIFIED_AS_TEST_ARTIFACT OPEN ACKNOWLEDGED_EXCEPTION test-operator");
        // The event, its copy and the judgement about it are what they were.
        assertThat(database.count("ledger_snapshots", "transaction_id = ? AND event_id = ? AND amount = 100.00 "
                + "AND outcome = 'INCONCLUSIVE'", artifact.id(), eventId)).isOne();

        Response summary = api.read("/summary");
        assertThat(List.of(summary.<Integer>get("$.acknowledgedTestArtifacts"),
                summary.<Integer>get("$.acknowledgedExceptions"), summary.<Integer>get("$.inconclusiveRecords"),
                summary.<Integer>get("$.confirmedDiscrepancies"), summary.<Integer>get("$.pendingVerification"),
                summary.<Integer>get("$.openCases"))).containsExactly(1, 0, 0, 0, 0, 0);
        assertThat(summary.<List<Double>>get("$.acknowledgedTestArtifactAmounts[*].amount")).containsExactly(100.0);
        assertThat(summary.<List<Double>>get("$.amountsUnderInvestigation[*].amount")).isEmpty();
        assertThat(summary.<List<Double>>get("$.inconclusiveAmounts[*].amount")).isEmpty();
        assertThat(summary.<Boolean>get("$.clean")).isFalse();
    }

    @Test
    void verifyingAgainKeepsTheClassification() {
        classify(register(artifact)).assertStatus(200);

        clock.advance(Duration.ofHours(1));
        verify();

        assertThat(status()).isEqualTo("ACKNOWLEDGED_EXCEPTION");
        assertThat(history()).hasSize(2);
    }

    /** It looks exactly like the others, but nothing proves where it comes from. */
    @Test
    void sameAmountTypeAndTimeAreNoEvidence() {
        LedgerSnapshot lookalike = TestPayment.deposit("100.00", longAgo);
        UUID testRun = register(lookalike);

        classify(testRun).assertProblem(409, "TEST_EVIDENCE_MISSING");
        classify(UUID.randomUUID()).assertProblem(409, "TEST_EVIDENCE_MISSING");

        assertThat(api.read("/cases/{id}/test-runs", caseId).<List<Object>>get("$")).isEmpty();
        assertThat(status()).isEqualTo("OPEN");
        assertThat(api.read("/cases/{id}", caseId).<String>get("$.finding.category")).isEqualTo("INCONCLUSIVE");
        assertThat(database.count("operator_actions", "refusal_code = 'TEST_EVIDENCE_MISSING' AND target_id = ?",
                UUID.fromString(caseId))).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reference", "type", "time"})
    void reportThatDisagreesWithTheEventIsNoEvidence(String difference) {
        UUID testRun = register(new LedgerSnapshot(artifact.id(),
                difference.equals("reference") ? UUID.randomUUID() : artifact.referenceId(),
                difference.equals("type") ? TransactionType.TRANSFER : TransactionType.DEPOSIT, artifact.amount(),
                "USD", null, null, artifact.creditedAccountId(),
                difference.equals("time") ? longAgo.plusSeconds(3600) : artifact.createdAt()));

        assertThat(api.read("/cases/{id}/test-runs", caseId).<Boolean>get("$[0].matching")).isFalse();
        classify(testRun).assertProblem(409, "TEST_EVIDENCE_MISSING");
    }

    /** The ledger has returned it before, so a real posting is missing now. */
    @Test
    void transactionThatTheLedgerOnceReturnedIsNoTestArtifact() {
        UUID testRun = register(artifact);
        projections.markTransactionsScanned(UUID.randomUUID(), List.of(artifact.id()));

        classify(testRun).assertProblem(409, "TEST_EVIDENCE_MISSING");
    }

    @Test
    void transactionInTheLedgerIsNoTestArtifact() {
        UUID testRun = register(artifact);
        sources.put(artifact);

        api.classify(caseId, UUID.randomUUID(), 0, testRun, REASON).assertProblem(409, "CASE_VERSION_CONFLICT");
        classify(testRun).assertProblem(409, "CLASSIFICATION_NOT_ALLOWED");

        assertThat(status()).as("the ledger has it, so nothing is wrong").isEqualTo("RESOLVED");
    }

    @Test
    void transactionWhoseReferenceAPaymentClaimsIsNoTestArtifact() {
        UUID testRun = register(artifact);
        sources.put(paymentClaiming(artifact.referenceId()));

        classify(testRun).assertProblem(409, "CLASSIFICATION_NOT_ALLOWED");

        assertThat(status()).isEqualTo("OPEN");
        assertThat(api.read("/cases/{id}", caseId).<String>get("$.finding.observed")).contains("related to payment ");
    }

    /** Real findings, even with a test report that names their transactions. */
    @Test
    void financialDiscrepanciesCannotBeClassified() {
        TestPayment missing = TestPayment.completed("200.00", longAgo);
        sources.put(missing.snapshot());
        verifier.verify(Subject.payment(missing.id));
        LedgerSnapshot transfer = TestPayment.unknownTransfer("50.00", longAgo);
        LedgerSnapshot reversal = TestPayment.reversal(transfer);
        sources.put(transfer, reversal);
        verifier.verify(Subject.transaction(transfer.id()));
        TestPayment wrongAmount = TestPayment.completed("80.00", longAgo);
        LedgerSnapshot posted = wrongAmount.posting(wrongAmount.transfer().id(), "USD", "90.00", wrongAmount.source,
                wrongAmount.destination);
        sources.put(wrongAmount.snapshot());
        sources.put(posted);
        verifier.verify(Subject.payment(wrongAmount.id));
        sources.integrity("customerLiabilities", "990.00", "balanceDiscrepancies", """
                [{"ledgerAccountId": "%s", "recordedBalance": 5.00, "journalBalance": 10.00}]"""
                .formatted(UUID.randomUUID()), "unbalancedTransactions", """
                [{"transactionId": "%s", "debits": 5.00, "credits": 10.00}]""".formatted(transfer.id()));
        verifier.verify(Subject.LEDGER);
        UUID testRun = register(missing.transfer(), transfer, reversal, posted, artifact);

        for (String type : new String[] {"MISSING_LEDGER_POSTING", "UNMATCHED_LEDGER_TRANSFER", "AMOUNT_MISMATCH",
                "BALANCE_PROJECTION_MISMATCH", "UNBALANCED_JOURNAL", "FUNDING_MISMATCH"}) {
            String id = api.read("/cases?type=" + type).get("$.content[0].id");
            classify(id, testRun).assertProblem(409, "CLASSIFICATION_NOT_ALLOWED");
            assertThat(api.read("/cases/{id}", id).<String>get("$.status")).as(type).isEqualTo("OPEN");
        }
        assertThat(database.count("reconciliation_findings", "status = 'ACKNOWLEDGED'")).isZero();
    }

    /** Test evidence is no way around the rules for historical transactions, and the other way round. */
    @Test
    void acknowledgementStaysLimitedToReversedTransactions() {
        register(artifact);

        api.act(caseId, "acknowledgement").assertProblem(409, "ACKNOWLEDGEMENT_NOT_ALLOWED");

        assertThat(status()).isEqualTo("OPEN");
    }

    @Test
    void classificationNeedsAnswersFromBothServices() {
        UUID testRun = register(artifact);
        for (String service : new String[] {"/ledger/", "/payments/"}) {
            sources.fail(service);
            classify(testRun).assertProblem(503, "VERIFICATION_UNAVAILABLE");
            sources.restore();
        }

        assertThat(status()).isEqualTo("OPEN");
        assertThat(database.count("reconciliation_findings", "status = 'ACKNOWLEDGED'")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"reason\": \"Published by a restarted test instance\"",
            "\"testRunId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\"",
            "\"testRunId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"reason\": \"Test data\"",
            "\"testRunId\": \"IdempotencyIT\", \"reason\": \"Published by a restarted test instance\""})
    void evidenceAndADetailedReasonAreRequired(String fields) {
        api.send(asOperator(post("/api/v1/reconciliation/cases/{id}/test-artifact", caseId)),
                "{\"actionId\": \"%s\", \"version\": 0, %s}".formatted(UUID.randomUUID(), fields))
                .assertProblem(400, "INVALID_RECONCILIATION_REQUEST");

        assertThat(database.count("operator_actions", "TRUE")).isZero();
    }

    @Test
    void repeatedRequestIsCarriedOutOnce() throws Exception {
        UUID testRun = register(artifact);
        UUID action = UUID.randomUUID();

        List<Response> responses = Concurrently.run(4, i -> api.classify(caseId, action, 0, testRun, REASON));

        assertThat(responses).allMatch(response -> response.status() == 200);
        assertThat(responses).filteredOn(response -> response.replayed().equals("false")).hasSize(1);
        assertThat(api.classify(caseId, action, 0, testRun, REASON).assertStatus(200).replayed()).isEqualTo("true");
        assertThat(history()).hasSize(2);
        api.classify(caseId, action, 0, UUID.randomUUID(), REASON).assertProblem(409, "OPERATOR_ACTION_CONFLICT");
    }

    @Test
    void onlyOneOfSeveralOperatorsClassifies() throws Exception {
        UUID testRun = register(artifact);

        List<Response> responses = Concurrently.run(6,
                i -> api.classify(caseId, UUID.randomUUID(), 0, testRun, REASON + " " + i));

        assertThat(responses).filteredOn(response -> response.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() == 409).hasSize(5);
        assertThat(history()).hasSize(2);
        assertThat(database.count("operator_actions", "action_type = 'CLASSIFY_TEST_ARTIFACT'")).isEqualTo(6);
        classify(testRun).assertProblem(409, "CLASSIFICATION_NOT_ALLOWED");
    }

    /** The record is reconciled now, but the classification was wrong. Somebody has to know. */
    @Test
    void postingThatAppearsInTheLedgerReopensTheCase() {
        classify(register(artifact)).assertStatus(200);
        sources.put(artifact);
        clock.advance(Duration.ofHours(1));

        verify();

        Response reopened = api.read("/cases/{id}", caseId);
        assertThat(reopened.<String>get("$.status")).isEqualTo("OPEN");
        assertThat(reopened.<Integer>get("$.timesReopened")).isOne();
        assertThat(reopened.<String>get("$.severity")).isEqualTo("HIGH");
        assertThat(reopened.<String>get("$.finding.category")).isEqualTo("INCONCLUSIVE");
        assertThat(reopened.<Object>get("$.finding.testRunId")).isNull();
        assertThat(reopened.<String>get("$.finding.observed"))
                .contains("although it was classified as a test artifact");
        assertThat(api.read("/summary").<Integer>get("$.acknowledgedTestArtifacts")).isZero();

        // Only a second look can close it, and the history still shows all of it.
        api.act(caseId, "recheck").assertStatus(200);
        assertThat(history()).containsExactly("OPENED null OPEN null",
                "CLASSIFIED_AS_TEST_ARTIFACT OPEN ACKNOWLEDGED_EXCEPTION test-operator",
                "REOPENED ACKNOWLEDGED_EXCEPTION OPEN null", "RESOLVED OPEN RESOLVED null",
                "RECHECKED RESOLVED RESOLVED test-operator");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void paymentThatClaimsTheTransactionReopensTheCase(boolean byTransaction) {
        classify(register(artifact)).assertStatus(200);
        PaymentSnapshot payment = byTransaction
                ? TestPayment.of("100.00", PaymentStatus.INITIATED, longAgo).completedAs(artifact.id()).snapshot()
                : paymentClaiming(artifact.referenceId());
        sources.put(payment);

        verify();

        assertThat(status()).isEqualTo("OPEN");
        assertThat(history()).endsWith("REOPENED ACKNOWLEDGED_EXCEPTION OPEN null");
        assertThat(database.count("reconciliation_findings", "test_run_id IS NOT NULL")).isZero();
    }

    @Test
    void reportIsRegisteredOnceAndMustNameTransactions() {
        String report = TestReport.naming(artifact);
        UUID testRun = TestReport.register(database, report);

        assertThat(TestReport.register(database, report)).isEqualTo(testRun);

        assertThat(database.count("test_runs", "TRUE")).isOne();
        assertThatThrownBy(() -> TestReport.register(database, TestReport.naming()))
                .hasMessageContaining("does not name any posted transaction");
        assertThatThrownBy(() -> TestReport.register(database, artifact.id().toString()))
                .hasMessageContaining("not the XML report");
        assertThatThrownBy(() -> TestReport.register(database,
                TestReport.naming(TestPayment.deposit("1.00", longAgo)).replace("PostingEngine", "OtherLogger")))
                .hasMessageContaining("does not name any posted transaction");
    }

    /** The service, and so every operator, can only read the evidence. Nobody can change it. */
    @Test
    void evidenceCannotBeInventedOrChanged() {
        UUID testRun = register(artifact);
        JdbcTemplate service = database.asService();

        assertThatThrownBy(() -> service.queryForObject("SELECT register_test_run(?, 'x', ?, 'x')", UUID.class,
                TestReport.naming(artifact), TestReport.COMMIT)).hasMessageContaining("permission denied");
        for (String statement : new String[] {"INSERT INTO test_run_postings SELECT * FROM test_run_postings",
                "UPDATE test_run_postings SET transaction_id = gen_random_uuid()", "DELETE FROM test_run_postings",
                "UPDATE test_runs SET test_class = 'x'", "DELETE FROM test_runs"}) {
            assertThatThrownBy(() -> service.execute(statement)).hasMessageContaining("permission denied");
            if (!statement.startsWith("INSERT")) {
                assertThatThrownBy(() -> database.asOwner().execute(statement))
                        .hasMessageContaining("permanent record");
            }
        }
        classify(testRun).assertStatus(200);
        for (String table : new String[] {"case_history", "operator_actions"}) {
            assertThatThrownBy(() -> service.execute("DELETE FROM " + table))
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> database.asOwner().execute("UPDATE " + table + " SET operator = 'x'"))
                    .hasMessageContaining("permanent record");
        }
    }

    /** The rules hold even if the application has a bug. */
    @Test
    void databaseRefusesAClassificationWithoutEvidenceOrAction() {
        UUID testRun = register(artifact);
        UUID otherRun = register(TestPayment.deposit("100.00", longAgo));

        assertThatThrownBy(() -> closeDirectly(otherRun))
                .hasMessageContaining("fk_reconciliation_findings_test_run");
        assertThatThrownBy(() -> closeDirectly(null))
                .hasMessageContaining("ck_reconciliation_findings_acknowledged");
        assertThatThrownBy(() -> closeDirectly(testRun)).hasMessageContaining("needs an operator action");
        assertThatThrownBy(() -> database.asService().update(
                "UPDATE reconciliation_findings SET test_run_id = ?", testRun))
                .hasMessageContaining("ck_reconciliation_findings_acknowledged");
        assertThat(status()).isEqualTo("OPEN");
    }

    private void closeDirectly(UUID testRun) {
        database.asService().execute("""
                WITH found AS (
                    UPDATE investigation_cases SET status = 'ACKNOWLEDGED_EXCEPTION',
                        resolution = 'VERIFIED_TEST_ARTIFACT', closed_at = now() WHERE id = '%s' RETURNING finding_id)
                UPDATE reconciliation_findings SET status = 'ACKNOWLEDGED', test_run_id = %s
                WHERE id = (SELECT finding_id FROM found)
                """.formatted(caseId, testRun == null ? "NULL" : "'" + testRun + "'"));
    }

    /** A held payment that would use the reference of the transaction. It has not moved any money. */
    private PaymentSnapshot paymentClaiming(UUID reference) {
        PaymentSnapshot held = TestPayment.of("100.00", PaymentStatus.FRAUD_REVIEW, longAgo).snapshot();
        return new PaymentSnapshot(held.id(), held.paymentReference(), held.sourceAccountId(),
                held.destinationAccountId(), held.amount(), held.currency(), held.status(), reference, null,
                held.eventSequence(), held.createdAt(), held.updatedAt(), held.refunds());
    }

    private UUID register(LedgerSnapshot... posted) {
        return TestReport.register(database, TestReport.naming(posted));
    }

    private Response classify(UUID testRun) {
        return classify(caseId, testRun);
    }

    private Response classify(String id, UUID testRun) {
        return api.classify(id, UUID.randomUUID(), api.read("/cases/{id}", id).<Integer>get("$.version"), testRun,
                REASON);
    }

    private String openCase(LedgerSnapshot transaction) {
        assertThat(verifier.verify(Subject.transaction(transaction.id())).outcome()).isEqualTo(Outcome.INCONCLUSIVE);
        return api.read("/cases?type=UNKNOWN_OR_INCONCLUSIVE").get("$.content[0].id");
    }

    private void verify() {
        verifier.verify(Subject.transaction(artifact.id()));
    }

    private String status() {
        return api.read("/cases/{id}", caseId).get("$.status");
    }

    private List<String> history() {
        return database.asOwner().queryForList("SELECT concat_ws(' ', entry_type, coalesce(previous_status, 'null'), "
                + "new_status, coalesce(operator, 'null')) FROM case_history WHERE case_id = ?::uuid "
                + "ORDER BY recorded_order", String.class, caseId);
    }
}
