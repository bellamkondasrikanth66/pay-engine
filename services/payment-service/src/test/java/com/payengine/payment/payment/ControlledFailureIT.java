package com.payengine.payment.payment;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.payengine.observability.Measurements;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The failures that the Simulation Lab can ask for, and who cannot. */
@IntegrationTest
class ControlledFailureIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private MutableClock clock;

    @Autowired
    private Measurements measurements;

    private final UUID workspace = UUID.randomUUID();

    private UUID source;

    private UUID destination;

    @BeforeEach
    void openWorkspace() {
        payments.reset();
        workspaces.register(workspace);
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @Test
    void lostResponseFollowsARealTransferAndIsFoundAgain() {
        long simulated = measurements.timed("payengine.payments.duration", "controlled_failure", "true");
        long others = measurements.timed("payengine.payments.duration", "controlled_failure", "false");
        String id = pay("LEDGER_RESPONSE_LOST").assertStatus(202, "PENDING_CONFIRMATION").id();
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);

        recoverAfterRetryDelay();

        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(measurements.timed("payengine.payments.duration", "controlled_failure", "true"))
                .isEqualTo(simulated + 1);
        assertThat(measurements.timed("payengine.payments.duration", "controlled_failure", "false")).isEqualTo(others);
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(attempts(id)).endsWith("LEDGER_TRANSFER UNKNOWN", "LEDGER_LOOKUP SUCCEEDED");
    }

    @Test
    void outageSendsNothingAndTheNextAttemptSucceeds() {
        String id = pay("LEDGER_UNAVAILABLE").assertStatus(202, "RETRY_SCHEDULED").id();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();

        recoverAfterRetryDelay();

        assertThat(status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(attempts(id)).endsWith(
                "LEDGER_TRANSFER UNAVAILABLE", "ACCOUNT_VALIDATION SUCCEEDED", "LEDGER_TRANSFER SUCCEEDED");
    }

    @Test
    void failureOfOnePaymentDoesNotAffectTheNext() {
        pay("LEDGER_UNAVAILABLE").assertStatus(202, "RETRY_SCHEDULED");

        pay(null).assertStatus(201, "COMPLETED");
    }

    @Test
    void onlyTheEventAboutTheCompletedPaymentIsDelayed() {
        String id = pay("NOTIFICATION_DELAYED").assertStatus(201, "COMPLETED").id();

        assertThat(delays(id)).endsWith(ControlledFailure.DELAY)
                .filteredOn(delay -> !delay.isZero()).hasSize(1);
        assertThat(delays(pay(null).id())).containsOnly(Duration.ZERO);
        Response events = payments.perform(as("account-service", workspace,
                get("/internal/v1/payments/verification/{id}/events", id)));
        assertThat(events.<List<String>>get("$[*].type")).first().isEqualTo("PAYMENT_INITIATED");
        assertThat(events.<List<String>>get("$[*].type")).last().isEqualTo("PAYMENT_COMPLETED");
        assertThat(events.<List<String>>get("$[*].publishedAt")).containsOnlyNulls();
    }

    @Test
    void nobodyElseCanAskForAFailure() {
        for (String caller : List.of("api-gateway", "nobody")) {
            pay(caller, workspace, "LEDGER_UNAVAILABLE").assertProblem(403, "CONTROLLED_FAILURE_NOT_ALLOWED");
        }
        pay("account-service", WorkspaceContext.DEVELOPMENT, "LEDGER_UNAVAILABLE")
                .assertProblem(403, "CONTROLLED_FAILURE_NOT_ALLOWED");
        assertThat(pay("account-service", workspace, "EVERYTHING").status()).isEqualTo(400);

        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    @Test
    void databaseKeepsTheFailureAsItWasAndAwayFromDevelopment() {
        String id = pay(null).id();
        String developers = payments.pay("10").id();

        assertThatThrownBy(() -> database.asServiceIn(workspace).update(
                "UPDATE payments SET controlled_failure = 'LEDGER_UNAVAILABLE' WHERE id = ?", UUID.fromString(id)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> database.asOwner().update(
                "UPDATE payments SET controlled_failure = 'LEDGER_UNAVAILABLE' WHERE id = ?",
                UUID.fromString(developers))).isInstanceOf(DataAccessException.class);
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }

    private Response pay(String failure) {
        return pay("account-service", workspace, failure);
    }

    private Response pay(String caller, UUID where, String failure) {
        MockHttpServletRequestBuilder request = as(caller, where,
                post("/api/v1/payments").header("Idempotency-Key", newKey()));
        if (failure != null) {
            request.header("X-Controlled-Failure", failure);
        }
        return payments.send(request, body(source, destination, "100.00"));
    }

    private static MockHttpServletRequestBuilder as(String caller, UUID workspace,
            MockHttpServletRequestBuilder request) {
        if (caller.equals("nobody")) {
            return request.header("X-Workspace-Id", workspace);
        }
        String secret = "test-only-0123456789-"
                + (caller.equals("api-gateway") ? "API_GATEWAY" : "ACCOUNT") + "_SERVICE_SECRET";
        return request.header("X-Workspace-Id", workspace).header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString((caller + ":" + secret).getBytes()));
    }

    private String status(String id) {
        return database.asOwnerIn(workspace).queryForObject("SELECT status FROM payments WHERE id = ?", String.class,
                UUID.fromString(id));
    }

    private List<String> attempts(String id) {
        return database.asOwnerIn(workspace).queryForList("SELECT operation_type || ' ' || outcome "
                + "FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number", String.class,
                UUID.fromString(id));
    }

    private List<Duration> delays(String id) {
        return database.asOwnerIn(workspace).query("SELECT created_at, next_attempt_at FROM outbox_events "
                + "WHERE aggregate_id = ? ORDER BY aggregate_sequence", (row, number) -> Duration.between(
                        row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant()), UUID.fromString(id));
    }
}
