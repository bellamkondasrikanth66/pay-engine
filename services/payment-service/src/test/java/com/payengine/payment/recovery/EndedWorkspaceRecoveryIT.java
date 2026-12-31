package com.payengine.payment.recovery;

import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.LedgerStub.Request;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import com.payengine.workspace.Workspaces;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A visitor's session can expire, or be reset, while money is moving. Both retire the workspace,
 * and what has begun must still end exactly once.
 */
@IntegrationTest
class EndedWorkspaceRecoveryIT {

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

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void workspaceEndsWhileTheLedgerIsPosting() throws Exception {
        Fault.Delay delay = new Fault.Delay();
        ledger.failNext(delay);
        CompletableFuture<Response> payment = CompletableFuture.supplyAsync(this::pay);
        delay.awaitArrival();

        workspaces.retire(workspace);
        delay.proceed().countDown();

        String id = payment.get(20, TimeUnit.SECONDS).assertStatus(201, "COMPLETED").id();
        assertThat(status("payments", id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        pay().assertProblem(409, "WORKSPACE_ENDED");
    }

    @Test
    void lostLedgerResponseIsResolvedAfterTheEnd() {
        ledger.failNext(new Fault.LostResponse());
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        workspaces.retire(workspace);
        assertThat(workspaces.purge(workspace)).as("removed with an open payment").isFalse();

        recoverAfterRetryDelay();

        assertThat(status("payments", id)).isEqualTo("COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }

    @Test
    void lostLedgerRequestIsSentAgainAfterTheEnd() {
        ledger.failNext(new Fault.LostRequest());
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        workspaces.retire(workspace);

        recoverAfterRetryDelay();

        assertThat(status("payments", id)).isEqualTo("COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(2)
                .extracting(Request::key).containsOnly(ledger.postingRequestsFor(source).getFirst().key());
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void refundIsFinishedAfterTheEnd() {
        Response payment = pay().assertStatus(201, "COMPLETED");
        UUID transaction = database.asOwnerIn(workspace).queryForObject(
                "SELECT ledger_transaction_id FROM payments WHERE id = ?", UUID.class, UUID.fromString(payment.id()));
        ledger.failNext(new Fault.LostResponse());
        String refund = refund(payment.id()).assertStatus(202, "PENDING_CONFIRMATION").id();
        workspaces.retire(workspace);
        assertThat(workspaces.purge(workspace)).as("removed with an open refund").isFalse();

        recoverAfterRetryDelay();

        assertThat(status("refunds", refund)).isEqualTo("COMPLETED");
        assertThat(status("payments", payment.id())).isEqualTo("REFUNDED");
        assertThat(ledger.reversalsOf(transaction)).isEqualTo(1);
        assertThat(ledger.postingRequestsFor(transaction)).hasSize(1);
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }

    private Response pay() {
        return payments.send(asVisitor(post("/api/v1/payments").header("Idempotency-Key", newKey())),
                body(source, destination, "200"));
    }

    private Response refund(String payment) {
        return payments.send(asVisitor(post("/api/v1/payments/{id}/refund", payment)
                .header("Idempotency-Key", newKey())), "{\"reason\": \"Customer requested refund\"}");
    }

    private String status(String collection, String id) {
        return payments.perform(asVisitor(get("/api/v1/" + collection + "/{id}", id))).get("$.status");
    }

    private MockHttpServletRequestBuilder asVisitor(MockHttpServletRequestBuilder request) {
        String credentials = "api-gateway:test-only-0123456789-API_GATEWAY_SERVICE_SECRET";
        return request.header("X-Workspace-Id", workspace)
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes()));
    }
}
