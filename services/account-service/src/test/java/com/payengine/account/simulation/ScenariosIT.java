package com.payengine.account.simulation;

import java.util.List;
import java.util.UUID;

import com.payengine.account.simulation.FakeServices.Request;
import com.payengine.account.simulation.SimulationTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** What each scenario does, and that it does not call everything a success. */
@SimulationTest
class ScenariosIT {

    private static final String PAYMENTS = "/api/v1/payments";

    @Autowired
    private SimulationTestClient lab;

    @Autowired
    private FakeServices services;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID visitor;

    @BeforeEach
    void launch() {
        visitor = lab.newVisitor();
    }

    @Test
    void duplicatePaymentMovesMoneyOnce() {
        Response run = lab.complete(visitor, "duplicate-payment").assertResult("PASSED");

        List<Request> sent = services.requests("POST", PAYMENTS);
        assertThat(sent).hasSize(5).extracting(Request::key).containsOnly(sent.getFirst().key());
        assertThat(sent).extracting(Request::correlationId).containsOnly(run.<String>get("$.id"));
        assertThat(sent).extracting(Request::workspace).containsOnly(lab.lab(visitor));
        assertThat(run.<List<Boolean>>get("$.evidence.requests[*].duplicate"))
                .containsExactlyInAnyOrder(false, true, true, true, true);
        assertThat(run.<List<Object>>get("$.evidence.payments")).hasSize(1);
        assertThat(run.<List<Object>>get("$.evidence.ledgerTransactions")).hasSize(1);
        assertThat(run.sourceBalances()).containsExactly(500.0, 400.0);
        assertThat(run.steps()).startsWith("Accounts opened").contains("Virtual balance deposited",
                "5 payment requests sent together", "Payment stored", "Ledger committed the transfer",
                "Payment completed", "Duplicate requests recognized").last().isEqualTo("Balances recorded: after");
        assertThat(run.<String>get("$.executionType")).isEqualTo("LIVE");
    }

    @Test
    void concurrentPaymentsCannotOverdrawTheAccount() {
        Response run = lab.complete(visitor, "concurrent-payments").assertResult("PASSED");

        assertThat(services.requests("POST", PAYMENTS)).extracting(Request::key).hasSize(5).doesNotHaveDuplicates();
        assertThat(run.<List<String>>get("$.evidence.payments[*].status")).containsExactlyInAnyOrder("COMPLETED",
                "COMPLETED", "REJECTED", "REJECTED", "REJECTED");
        assertThat(run.sourceBalances()).containsExactly(250.0, 50.0);
        assertThat(services.reserved(visitor)).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({
            "insufficient-balance, REJECTED, INSUFFICIENT_FUNDS, 100.0",
            "high-value-payment, FRAUD_REVIEW, FRAUD_REVIEW_REQUIRED, 8000.0",
            "fraudulent-payment, REJECTED, PAYMENT_DECLINED, 12000.0"})
    void expectedRefusalIsASuccess(String scenario, String status, String reason, double balance) {
        Response run = lab.complete(visitor, scenario).assertResult("PASSED");

        assertThat(run.<String>get("$.evidence.payments[0].status")).isEqualTo(status);
        assertThat(run.<String>get("$.evidence.payments[0].failureCode")).isEqualTo(reason);
        assertThat(run.<List<Object>>get("$.evidence.ledgerTransactions")).isEmpty();
        assertThat(run.sourceBalances()).containsExactly(balance, balance);
        assertThat(services.transfers(lab.lab(visitor))).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "lost-response, LEDGER_RESPONSE_LOST, 'Outcome unknown, payment waits for proof'",
            "service-outage, LEDGER_UNAVAILABLE, Retry scheduled"})
    void interruptedPaymentIsPendingUntilItHasRecovered(String scenario, String failure, String step) {
        services.recover(false);
        String id = lab.start(visitor, scenario).assertStatus(202).get("$.id");
        lab.work(visitor);

        Response waiting = lab.run(visitor, id).assertResult("PENDING_RECOVERY");
        assertThat(waiting.<String>get("$.waitingFor")).contains("finish the payment");
        assertThat(waiting.steps()).contains(step).doesNotContain("Payment completed");
        assertThat(waiting.<String>get("$.executionType")).isEqualTo("CONTROLLED_FAILURE");
        lab.work(visitor);
        lab.run(visitor, id).assertResult("PENDING_RECOVERY");

        services.recover(true);
        Response run = lab.finish(visitor, id).assertResult("PASSED");

        assertThat(run.steps()).contains(step, "Payment completed");
        assertThat(run.sourceBalances()).containsExactly(500.0, 400.0);
        assertThat(services.requests("POST", PAYMENTS)).as("waiting sends nothing again").hasSize(1)
                .extracting(Request::failure).containsExactly(failure);
        assertThat(services.transfers(lab.lab(visitor))).isEqualTo(1);
    }

    @Test
    void notificationArrivesAfterThePayment() {
        Response run = lab.complete(visitor, "delayed-notification").assertResult("PASSED");

        assertThat(run.steps()).containsSubsequence("Payment completed", "Event published", "Notifications created");
        assertThat(services.requests("POST", PAYMENTS)).extracting(Request::failure)
                .containsExactly("NOTIFICATION_DELAYED");
    }

    @Test
    void refundRestoresTheBalancesAndKeepsTheTransfer() {
        Response run = lab.complete(visitor, "payment-refund").assertResult("PASSED");

        assertThat(run.sourceBalances()).containsExactly(500.0, 300.0, 500.0);
        assertThat(run.<List<String>>get("$.evidence.balances[*].moment"))
                .containsExactly("Before", "After the payment", "After the refund");
        assertThat(run.<List<String>>get("$.evidence.ledgerTransactions[*].type"))
                .containsExactly("TRANSFER", "REVERSAL");
        assertThat(run.<List<Integer>>get("$.evidence.requests[*].httpStatus")).containsExactly(201, 201, 200, 409);
        assertThat(run.<String>get("$.evidence.payments[0].status")).isEqualTo("REFUNDED");
    }

    @Test
    void integrityCheckReadsBothWorkspacesAndChangesNothing() {
        Response first = lab.complete(visitor, "financial-integrity").assertResult("PASSED");
        assertThat(first.<List<String>>get("$.evidence.notes")).anyMatch(note -> note.contains("No other simulation"))
                .anyMatch(note -> note.contains("automatic reconciliation has not examined"));
        lab.complete(visitor, "payment-refund");
        int before = services.requests("POST", ".*").size();

        Response second = lab.complete(visitor, "financial-integrity").assertResult("PASSED");

        assertThat(services.requests("POST", ".*")).hasSize(before);
        assertThat(second.<List<String>>get("$.evidence.expectations[*].title"))
                .anyMatch(title -> title.startsWith("Your workspace:"))
                .anyMatch(title -> title.startsWith("Your simulations:"));
        assertThat(services.reserved(visitor)).as("only the refund has used a payment").isEqualTo(1);
    }

    @Test
    void integrityCheckFindsMoneyThatNoPaymentExplains() {
        lab.complete(visitor, "duplicate-payment");
        services.postWithoutPayment(lab.lab(visitor), UUID.randomUUID(), UUID.randomUUID());

        Response run = lab.complete(visitor, "financial-integrity").assertResult("FAILED");

        assertThat(run.contradictions()).contains("Your simulations: postings without a payment or refund",
                "Your simulations: records of an unknown account", "Your simulations: negative customer balances");
    }

    /** The result has to come from the records. Otherwise this would look the same. */
    @ParameterizedTest
    @ValueSource(strings = {"duplicate-payment", "concurrent-payments", "insufficient-balance", "lost-response",
            "payment-refund"})
    void wrongPostingsMakeTheScenarioFail(String scenario) {
        services.breakTheLedger();

        Response run = lab.complete(visitor, scenario).assertResult("FAILED");

        assertThat(run.contradictions()).contains("Transfers in the ledger");
    }

    @Test
    void visitorsOwnWorkspaceStaysUntouched() {
        lab.complete(visitor, "concurrent-payments");

        assertThat(lab.in(visitor, () -> jdbc.queryForObject("SELECT count(*) FROM accounts", Integer.class))).isZero();
        assertThat(services.payments(visitor)).isZero();
        assertThat(services.payments(lab.lab(visitor))).isEqualTo(5);
        assertThat(lab.lab(visitor)).isNotEqualTo(visitor);
        lab.complete(visitor, "duplicate-payment");
        assertThat(lab.in(lab.lab(visitor), () -> jdbc.queryForObject("SELECT count(*) FROM accounts", Integer.class)))
                .as("two new ones for each run").isEqualTo(4);
    }
}
