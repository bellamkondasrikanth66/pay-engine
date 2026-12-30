package com.payengine.payment.payment;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentIdempotencyIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    private final String key = newKey();

    private UUID source;

    private UUID destination;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @Test
    void repeatedRequestReturnsTheSamePayment() {
        Response first = payments.pay(key, body(source, destination, "200"));

        // Another way to write the same request.
        Response second = payments.pay(key, """
                {"amount":200.000,"currency":"USD","description":" Payment for services ",
                 "destinationAccountId":"%s","sourceAccountId":"%s"}""".formatted(destination, source));

        second.assertStatus(200, "COMPLETED");
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.replayed()).isEqualTo("true");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(accounts.requestsFor(source)).isEqualTo(1);
    }

    @Test
    void repeatedRequestReportsTheSameRejection() {
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        Response first = payments.pay(key, body(source, destination, "200"));

        Response second = payments.pay(key, body(source, destination, "200"));

        second.assertProblem(422, "INSUFFICIENT_FUNDS");
        assertThat(second.<Object>get("$.payment")).isEqualTo(first.get("$.payment"));
        assertThat(second.replayed()).isEqualTo("true");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }

    @Test
    void sameKeyWithAnotherAmountIsAConflict() {
        payments.pay(key, body(source, destination, "200"));

        payments.pay(key, body(source, destination, "201")).assertProblem(409, "IDEMPOTENCY_CONFLICT");

        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void sameKeyWithAnotherDestinationIsAConflict() {
        payments.pay(key, body(source, destination, "200"));

        payments.pay(key, body(source, accounts.openAccount(), "200")).assertProblem(409, "IDEMPOTENCY_CONFLICT");
    }

    @Test
    void sameKeyForARefundIsAConflict() {
        String paymentId = payments.pay(key, body(source, destination, "200")).id();

        payments.refund(key, paymentId, "{\"reason\": \"Mistake\"}").assertProblem(409, "IDEMPOTENCY_CONFLICT");

        assertThat(payments.status(paymentId)).isEqualTo("COMPLETED");
    }

    @RepeatedTest(5)
    void concurrentIdenticalRequestsCreateOnePayment() throws Exception {
        List<Response> responses = Concurrently.run(30, i -> payments.pay(key, body(source, destination, "200")));

        assertThat(responses).extracting(Response::id).containsOnly(responses.getFirst().id());
        assertThat(responses).extracting(Response::status).containsOnlyOnce(201).isSubsetOf(200, 201, 202);
        assertThat(responses).extracting(Response::replayed).containsOnlyOnce("false");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(payments.read("/api/v1/payments?accountId={id}", source).<Integer>get("$.totalElements"))
                .isEqualTo(1);
        assertThat(payments.status(responses.getFirst().id())).isEqualTo("COMPLETED");
    }

    @Test
    void repeatedRequestDuringProcessingReturnsTheCurrentState() throws Exception {
        Fault.Delay delay = new Fault.Delay();
        ledger.failNext(delay);
        CompletableFuture<Response> first = CompletableFuture.supplyAsync(
                () -> payments.pay(key, body(source, destination, "200")));
        delay.awaitArrival();

        Response second = payments.pay(key, body(source, destination, "200"));

        second.assertStatus(202, "PROCESSING");
        assertThat(second.replayed()).isEqualTo("true");
        delay.proceed().countDown();
        first.get(20, TimeUnit.SECONDS).assertStatus(201, "COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
    }
}
