package com.payengine.payment.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentQueryIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private FraudServiceStub fraud;

    @Autowired
    private MutableClock clock;

    private UUID source;

    private UUID destination;

    /** Every test has a period of its own, so payments of other tests are never counted. */
    private Instant start;

    @BeforeEach
    void startNewPeriod() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
        clock.advance(Duration.ofDays(1));
        start = clock.instant();
    }

    @Test
    void pagesThroughPaymentsWithoutGapsOrDuplicates() {
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            // All have the same time, so only the ID can make the order definite.
            created.add(pay("1").id());
        }

        Response first = search("");
        Response second = search("&page=1");

        assertThat(first.<Integer>get("$.size")).isEqualTo(20);
        assertThat(first.<Integer>get("$.totalElements")).isEqualTo(25);
        assertThat(first.<Integer>get("$.totalPages")).isEqualTo(2);
        List<String> listed = new ArrayList<>(ids(first));
        listed.addAll(ids(second));
        assertThat(listed).hasSize(25).containsExactlyInAnyOrderElementsOf(created);
    }

    @Test
    void listsNewestFirstAndSortsByAmount() {
        String small = pay("5").id();
        clock.advance(Duration.ofSeconds(1));
        String large = pay("100").id();
        clock.advance(Duration.ofSeconds(1));
        String medium = pay("20").id();

        assertThat(ids(search(""))).containsExactly(medium, large, small);
        assertThat(ids(search("&sort=amount,desc"))).containsExactly(large, medium, small);
        assertThat(ids(search("&sort=amount"))).containsExactly(small, medium, large);
    }

    @Test
    void filtersByAccountOnEitherSide() {
        String outgoing = pay("5").id();
        String incoming = payments.pay(newKey(), body(destination, source, "5")).id();
        payments.pay("5");

        assertThat(ids(payments.read("/api/v1/payments?accountId={id}", source)))
                .containsExactlyInAnyOrder(outgoing, incoming);
    }

    @Test
    void filtersByStatus() {
        String completed = pay("5").id();
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String rejected = pay("5").get("$.payment.id");

        assertThat(ids(search("&status=COMPLETED"))).containsExactly(completed);
        assertThat(ids(search("&status=REJECTED"))).containsExactly(rejected);
    }

    @Test
    void filtersByReference() {
        Response payment = pay("5");
        pay("5");

        assertThat(ids(search("&reference=" + payment.get("$.paymentReference")))).containsExactly(payment.id());
    }

    @Test
    void filtersByDateIncludingTheStartAndExcludingTheEnd() {
        pay("5");
        clock.advance(Duration.ofHours(1));
        String inside = pay("5").id();
        Instant from = clock.instant();
        clock.advance(Duration.ofHours(1));
        pay("5");

        assertThat(ids(payments.read("/api/v1/payments?from={from}&to={to}", from, clock.instant())))
                .containsExactly(inside);
    }

    @Test
    void filtersByAmountIncludingBothLimits() {
        pay("9.99");
        String lower = pay("10").id();
        String upper = pay("20").id();
        pay("20.01");

        assertThat(ids(search("&minAmount=10&maxAmount=20&sort=amount"))).containsExactly(lower, upper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=101", "size=0", "page=-1", "status=PAID", "sort=description", "minAmount=-1",
            "minAmount=1.001", "from=yesterday", "from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z"})
    void refusesInvalidFilters(String query) {
        payments.read("/api/v1/payments?" + query).assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    @Test
    void describesTheWholeLifecycle() {
        String id = pay("5").id();

        Response history = payments.read("/api/v1/payments/{id}/history", id);

        assertThat(history.<List<String>>get("$[*].previousStatus"))
                .containsExactly(null, "INITIATED", "VALIDATING", "PROCESSING");
        assertThat(history.<List<String>>get("$[*].newStatus"))
                .containsExactly("INITIATED", "VALIDATING", "PROCESSING", "COMPLETED");
        assertThat(history.<List<String>>get("$[*].occurredAt")).doesNotContainNull().hasSize(4);
        assertThat(history.<List<String>>get("$[*].description")).doesNotContainNull();
    }

    @Test
    void reportsUnknownPayment() {
        payments.read("/api/v1/payments/{id}", UUID.randomUUID()).assertProblem(404, "PAYMENT_NOT_FOUND");
        payments.read("/api/v1/payments/{id}/history", UUID.randomUUID()).assertProblem(404, "PAYMENT_NOT_FOUND");
        payments.read("/api/v1/payments/{id}", "not-an-id").assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    @Test
    void summarizesEveryOutcomeOnce() {
        pay("100");
        pay("50.50");
        payments.refund(pay("30").id()).assertStatus(201, "COMPLETED");
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        pay("1000");
        ledger.failNext(new Fault.Problem(400, "VALIDATION_FAILED"));
        pay("1000");
        ledger.failNext(new Fault.LostResponse());
        pay("1000");
        ledger.failNext(new Fault.Problem(409, "DUPLICATE_REFERENCE"));
        pay("1000");
        fraud.decide(FraudDecision.REVIEW);
        pay("1000");

        Response summary = summary();

        assertThat(summary.body()).contains("\"totalPayments\":8", "\"completedPayments\":2",
                "\"refundedPayments\":1", "\"rejectedPayments\":1", "\"failedPayments\":1", "\"pendingPayments\":1",
                "\"manualReviewPayments\":1", "\"fraudReviewPayments\":1", "\"totalProcessedAmount\":180.50",
                "\"totalRefundedAmount\":30.00", "\"netProcessedAmount\":150.50", "\"successRate\":60.00");
    }

    @Test
    void refundMovesPaymentBetweenCountsAndKeepsTheProcessedAmount() {
        String id = pay("80").id();
        assertThat(summary().body()).contains("\"completedPayments\":1", "\"refundedPayments\":0",
                "\"totalProcessedAmount\":80.00", "\"totalRefundedAmount\":0.00", "\"netProcessedAmount\":80.00");

        ledger.failNext(new Fault.LostResponse());
        payments.refund(id).assertStatus(202, "PENDING_CONFIRMATION");
        assertThat(summary().body()).as("an unconfirmed refund is not counted").contains("\"completedPayments\":1",
                "\"refundedPayments\":0", "\"totalRefundedAmount\":0.00");

        String other = pay("80").id();
        payments.refund(other);
        assertThat(summary().body()).contains("\"totalPayments\":2", "\"completedPayments\":1",
                "\"refundedPayments\":1", "\"totalProcessedAmount\":160.00", "\"totalRefundedAmount\":80.00",
                "\"netProcessedAmount\":80.00", "\"successRate\":100.00");
    }

    @Test
    void summarizesPeriodWithoutPayments() {
        assertThat(summary().body()).contains("\"totalPayments\":0", "\"completedPayments\":0",
                "\"totalProcessedAmount\":0.00", "\"netProcessedAmount\":0.00", "\"successRate\":null");
    }

    @Test
    void summaryRespectsBothLimitsOfThePeriod() {
        pay("1");
        clock.advance(Duration.ofHours(1));
        Instant from = clock.instant();
        pay("2");
        clock.advance(Duration.ofHours(1));
        pay("4");

        assertThat(payments.read("/api/v1/payments/summary?from={from}&to={to}", from, clock.instant()).body())
                .contains("\"totalPayments\":1", "\"totalProcessedAmount\":2.00");
        assertThat(payments.read("/api/v1/payments/summary").status()).isEqualTo(200);
        payments.read("/api/v1/payments/summary?from=x").assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    private Response pay(String amount) {
        return payments.pay(newKey(), body(source, destination, amount));
    }

    private Response search(String filters) {
        return payments.read("/api/v1/payments?from=" + start + filters);
    }

    private Response summary() {
        return payments.read("/api/v1/payments/summary?from={from}", start);
    }

    private static List<String> ids(Response page) {
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        return page.get("$.content[*].id");
    }
}
