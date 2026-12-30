package com.payengine.reconciliation.investigation;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.support.Concurrently;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.ReconciliationTestClient.Response;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.reconciliation.verification.Verifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Operators can deal with a case, but only evidence can resolve it. */
@IntegrationTest
class CaseIT {

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private Verifier verifier;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private Instant longAgo;

    private TestPayment payment;

    private LedgerSnapshot historical;

    @BeforeEach
    void reset() {
        sources.reset();
        database.clear();
        longAgo = clock.instant().minus(Duration.ofDays(1));
        payment = TestPayment.completed("200.00", longAgo);
        sources.put(payment.snapshot());
    }

    @Test
    void confirmedFindingOpensOneCase() {
        String id = openCase();
        verify();
        clock.advance(Duration.ofDays(1));
        verify();

        Response found = api.read("/cases").assertStatus(200);
        assertThat(found.<Integer>get("$.totalElements")).isOne();
        assertThat(found.<String>get("$.content[0].reference")).matches("CASE-[0-9]+");
        assertThat(found.<String>get("$.content[0].severity")).isEqualTo("CRITICAL");
        assertThat(found.<String>get("$.content[0].finding.type")).isEqualTo("MISSING_LEDGER_POSTING");
        assertThat(found.<String>get("$.content[0].finding.paymentReference")).isEqualTo(payment.reference());
        assertThat(history(id)).containsExactly("OPENED null OPEN null");
    }

    @Test
    void operatorInvestigatesAndLeavesNotes() {
        String id = openCase();

        Response started = api.act(id, "investigation").assertStatus(200);
        assertThat(started.<String>get("$.status")).isEqualTo("INVESTIGATING");
        api.act(id, "notes", UUID.randomUUID(), "Asked for the bank's statement").assertStatus(200);

        assertThat(history(id)).containsExactly("OPENED null OPEN null",
                "INVESTIGATION_STARTED OPEN INVESTIGATING test-operator",
                "NOTE_ADDED INVESTIGATING INVESTIGATING test-operator");
        assertThat(api.read("/cases/{id}/history", id).<String>get("$[2].detail"))
                .isEqualTo("Asked for the bank's statement");
        api.act(id, "investigation").assertProblem(409, "CASE_STATUS_CONFLICT");
    }

    @Test
    void recheckDoesNotResolveACaseWhileTheDifferenceIsThere() {
        String id = openCase();

        Response checked = api.act(id, "recheck").assertStatus(200);

        assertThat(checked.<String>get("$.status")).isEqualTo("OPEN");
        assertThat(checked.<String>get("$.finding.status")).isEqualTo("CONFIRMED");
        assertThat(api.read("/cases/{id}/history", id).<String>get("$[1].detail"))
                .startsWith("The difference is still");
    }

    @Test
    void recheckResolvesACaseWithNewEvidence() {
        String id = openCase();
        sources.put(payment.transfer());

        Response checked = api.act(id, "recheck").assertStatus(200);

        assertThat(checked.<String>get("$.status")).isEqualTo("RESOLVED");
        assertThat(checked.<String>get("$.resolution")).isEqualTo("EVIDENCE_CONSISTENT");
        assertThat(checked.<String>get("$.closedAt")).isNotNull();
        assertThat(history(id)).containsExactly("OPENED null OPEN null", "RESOLVED OPEN RESOLVED null",
                "RECHECKED RESOLVED RESOLVED test-operator");
        // Notes stay possible.
        assertThat(api.act(id, "notes").assertStatus(200).<String>get("$.status")).isEqualTo("RESOLVED");
        api.act(id, "investigation").assertProblem(409, "CASE_STATUS_CONFLICT");
    }

    @Test
    void recheckWithoutAnAnswerLeavesTheCaseWaitingForEvidence() {
        String id = openCase();
        api.act(id, "investigation");
        sources.fail("/ledger/");

        Response checked = api.act(id, "recheck").assertStatus(200);
        assertThat(checked.<String>get("$.status")).isEqualTo("AWAITING_EVIDENCE");
        assertThat(checked.<String>get("$.finding.status")).isEqualTo("CONFIRMED");
        assertThat(api.read("/cases/{id}/history", id).<String>get("$[2].detail"))
                .startsWith("LEDGER_SERVICE did not answer");

        sources.restore();
        assertThat(api.act(id, "recheck").<String>get("$.status")).isEqualTo("INVESTIGATING");
    }

    @Test
    void returningDifferenceReopensTheSameCaseAndKeepsItsFirstDetection() {
        String id = openCase();
        String firstDetected = api.read("/cases/{id}", id).get("$.finding.firstDetectedAt");
        sources.put(payment.transfer());
        clock.advance(Duration.ofHours(1));
        verify();

        sources.remove(payment.transfer().id());
        clock.advance(Duration.ofHours(1));
        verify();

        Response reopened = api.read("/cases/{id}", id);
        assertThat(reopened.<String>get("$.status")).isEqualTo("OPEN");
        assertThat(reopened.<Integer>get("$.timesReopened")).isOne();
        assertThat(reopened.<String>get("$.closedAt")).isNull();
        assertThat(reopened.<Integer>get("$.finding.occurrences")).isEqualTo(2);
        assertThat(reopened.<String>get("$.finding.firstDetectedAt")).isEqualTo(firstDetected);
        assertThat(reopened.<String>get("$.finding.lastVerifiedAt")).isNotEqualTo(firstDetected);
        assertThat(history(id)).containsExactly("OPENED null OPEN null", "RESOLVED OPEN RESOLVED null",
                "REOPENED RESOLVED OPEN null");
        assertThat(database.count("investigation_cases", "TRUE")).isOne();
    }

    @Test
    void exactlyReversedTransferCanBeAcknowledgedAndStaysVisible() {
        String id = openHistoricalCase();

        Response acknowledged = api.act(id, "acknowledgement").assertStatus(200);
        assertThat(acknowledged.<String>get("$.status")).isEqualTo("ACKNOWLEDGED_EXCEPTION");
        assertThat(acknowledged.<String>get("$.resolution")).isEqualTo("NO_FINANCIAL_EFFECT");
        assertThat(acknowledged.<String>get("$.finding.status")).isEqualTo("ACKNOWLEDGED");

        verifyHistorical();
        assertThat(api.read("/cases/{id}", id).<String>get("$.status")).isEqualTo("ACKNOWLEDGED_EXCEPTION");
        assertThat(api.read("/findings?status=ACKNOWLEDGED").<Integer>get("$.totalElements")).isOne();
        api.act(id, "acknowledgement").assertProblem(409, "ACKNOWLEDGEMENT_NOT_ALLOWED");
    }

    /** The acknowledged state had no effect on any balance. This one has. */
    @Test
    void acknowledgementEndsWhenTheEvidenceChanges() {
        String id = openHistoricalCase();
        api.act(id, "acknowledgement").assertStatus(200);

        sources.put(TestPayment.reversal(historical));
        verifyHistorical();

        Response reopened = api.read("/cases/{id}", id);
        assertThat(reopened.<String>get("$.status")).isEqualTo("OPEN");
        assertThat(reopened.<String>get("$.severity")).isEqualTo("HIGH");
        assertThat(reopened.<String>get("$.finding.status")).isEqualTo("CONFIRMED");
        assertThat(history(id)).endsWith("REOPENED ACKNOWLEDGED_EXCEPTION OPEN null");
    }

    @Test
    void otherFindingsCannotBeAcknowledged() {
        String id = openCase();

        api.act(id, "acknowledgement").assertProblem(409, "ACKNOWLEDGEMENT_NOT_ALLOWED");

        assertThat(api.read("/cases/{id}", id).<String>get("$.status")).isEqualTo("OPEN");
        assertThat(database.count("operator_actions", "outcome = 'REFUSED' AND target_id = ?", UUID.fromString(id)))
                .isOne();
        assertThat(history(id)).hasSize(1);
    }

    @Test
    void acknowledgementNeedsCurrentEvidence() {
        String id = openHistoricalCase();
        sources.fail("/ledger/");

        api.act(id, "acknowledgement").assertProblem(503, "VERIFICATION_UNAVAILABLE");

        sources.restore();
        // The reversal turns out to be wrong only now, after the operator has read the case.
        UUID reversal = database.asOwner().queryForObject(
                "SELECT transaction_id FROM ledger_snapshots WHERE reversal_of = ?", UUID.class, historical.id());
        sources.remove(reversal);
        api.act(id, "acknowledgement").assertProblem(409, "CASE_VERSION_CONFLICT");
        assertThat(api.read("/cases/{id}", id).<String>get("$.finding.severity")).isEqualTo("HIGH");
    }

    @Test
    void decisionBasedOnAnOldVersionIsRefused() {
        String id = openCase();
        int seen = api.read("/cases/{id}", id).<Integer>get("$.version");
        clock.advance(Duration.ofSeconds(1));
        api.act(id, "notes").assertStatus(200);

        api.act(id, "investigation", UUID.randomUUID(), "Test", seen).assertProblem(409, "CASE_VERSION_CONFLICT");

        assertThat(api.read("/cases/{id}", id).<String>get("$.status")).isEqualTo("OPEN");
    }

    @Test
    void onlyOneOfTwoOperatorsStartsTheInvestigation() throws Exception {
        String id = openCase();
        int version = api.read("/cases/{id}", id).<Integer>get("$.version");

        List<Response> responses = Concurrently.run(4,
                i -> api.act(id, "investigation", UUID.randomUUID(), "Operator " + i, version));

        assertThat(responses).filteredOn(response -> response.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() == 409).hasSize(3);
        assertThat(history(id)).hasSize(2);
        assertThat(database.count("operator_actions", "target_id = ?", UUID.fromString(id))).isEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"investigation", "notes", "recheck"})
    void repeatedRequestIsCarriedOutOnce(String action) throws Exception {
        String id = openCase();
        UUID actionId = UUID.randomUUID();
        Integer version = action.equals("investigation") ? 0 : null;

        List<Response> responses = Concurrently.run(4, i -> api.act(id, action, actionId, "Test", version));

        assertThat(responses).allMatch(response -> response.status() == 200);
        assertThat(responses).filteredOn(response -> response.replayed().equals("false")).hasSize(1);
        assertThat(history(id)).hasSize(2);
        api.act(id, action, actionId, "Another reason", version).assertProblem(409, "OPERATOR_ACTION_CONFLICT");
        api.act(id, "notes", actionId, "Something else").assertProblem(409, "OPERATOR_ACTION_CONFLICT");
    }

    @Test
    void casesAreFiltered() {
        String missing = openCase();
        String historicalCase = openHistoricalCase();

        assertThat(ids("?severity=LOW")).containsExactly(historicalCase);
        assertThat(ids("?type=MISSING_LEDGER_POSTING&status=OPEN")).containsExactly(missing);
        assertThat(ids("?paymentReference=" + payment.reference())).containsExactly(missing);
        assertThat(ids("?status=RESOLVED")).isEmpty();
        assertThat(ids("?sort=updatedAt,asc&size=1&page=1")).hasSize(1);
        assertThat(ids("?from=" + clock.instant().plusSeconds(1))).isEmpty();
        api.read("/cases?status=CLOSED").assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
        api.read("/cases?sort=severity").assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
    }

    @Test
    void unknownCaseIsNotFound() {
        UUID unknown = UUID.randomUUID();

        api.read("/cases/{id}", unknown).assertProblem(404, "CASE_NOT_FOUND");
        api.read("/cases/{id}/history", unknown).assertProblem(404, "CASE_NOT_FOUND");
        api.act(unknown.toString(), "notes").assertProblem(404, "CASE_NOT_FOUND");
        api.act(unknown.toString(), "recheck").assertProblem(404, "CASE_NOT_FOUND");
    }

    /** The rules hold even if the application has a bug. */
    @Test
    void databaseRefusesToCloseACaseWithoutEvidence() {
        String id = openCase();
        String historicalId = openHistoricalCase();
        JdbcTemplate service = database.asService();

        assertThatThrownBy(() -> service.update("UPDATE investigation_cases SET status = 'RESOLVED', "
                + "resolution = 'EVIDENCE_CONSISTENT', closed_at = now() WHERE id = ?::uuid", id))
                .hasMessageContaining("must fit the evidence");
        assertThatThrownBy(() -> service.update("UPDATE reconciliation_findings SET status = 'RESOLVED', "
                + "resolved_at = now() WHERE id = (SELECT finding_id FROM investigation_cases WHERE id = ?::uuid)", id))
                .hasMessageContaining("must fit the evidence");
        assertThatThrownBy(() -> service.update("UPDATE reconciliation_findings SET status = 'ACKNOWLEDGED' "
                + "WHERE id = (SELECT finding_id FROM investigation_cases WHERE id = ?::uuid)", id))
                .hasMessageContaining("ck_reconciliation_findings_acknowledged");
        assertThatThrownBy(() -> service.execute("""
                WITH found AS (
                    UPDATE investigation_cases SET status = 'ACKNOWLEDGED_EXCEPTION',
                        resolution = 'NO_FINANCIAL_EFFECT', closed_at = now() WHERE id = '%s' RETURNING finding_id)
                UPDATE reconciliation_findings SET status = 'ACKNOWLEDGED' WHERE id = (SELECT finding_id FROM found)
                """.formatted(historicalId))).hasMessageContaining("needs an operator action");
    }

    @Test
    void historyCannotBeChanged() {
        String id = openCase();
        api.act(id, "notes").assertStatus(200);

        for (String table : new String[] {"case_history", "operator_actions"}) {
            for (String statement : new String[] {"UPDATE " + table + " SET operator = 'x'", "DELETE FROM " + table}) {
                assertThatThrownBy(() -> database.asService().update(statement))
                        .hasMessageContaining("permission denied");
                assertThatThrownBy(() -> database.asOwner().update(statement))
                        .hasMessageContaining("permanent record");
            }
        }
        assertThatThrownBy(() -> database.asService().update("DELETE FROM investigation_cases"))
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asService().update("DELETE FROM reconciliation_findings"))
                .hasMessageContaining("permission denied");
    }

    /** A transfer from before the payment service existed, which was reversed at that time. */
    private String openHistoricalCase() {
        historical = TestPayment.unknownTransfer("200.00", longAgo);
        sources.put(historical, TestPayment.reversal(historical));
        verifyHistorical();
        return api.read("/cases?type=UNMATCHED_LEDGER_TRANSFER").get("$.content[0].id");
    }

    private void verifyHistorical() {
        verifier.verify(Subject.transaction(historical.id()));
    }

    private String openCase() {
        verify();
        return api.read("/cases?type=MISSING_LEDGER_POSTING").get("$.content[0].id");
    }

    private void verify() {
        verifier.verify(Subject.payment(payment.id));
    }

    private List<String> ids(String query) {
        return api.read("/cases" + query).assertStatus(200).get("$.content[*].id");
    }

    private List<String> history(String id) {
        return database.asOwner().queryForList("SELECT concat_ws(' ', entry_type, coalesce(previous_status, 'null'), "
                + "new_status, coalesce(operator, 'null')) FROM case_history WHERE case_id = ?::uuid "
                + "ORDER BY recorded_order", String.class, id);
    }
}
