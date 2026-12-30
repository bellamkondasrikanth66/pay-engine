package com.payengine.payment.payment;

import java.util.List;
import java.util.UUID;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class PaymentCreationIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private PaymentDatabase database;

    private UUID source;

    private UUID destination;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @Test
    void completesPaymentAfterTheLedgerConfirms() {
        Response response = payments.pay(newKey(), body(source, destination, "200"));

        response.assertStatus(201, "COMPLETED");
        assertThat(response.replayed()).isEqualTo("false");
        assertThat(response.location()).endsWith("/api/v1/payments/" + response.id());
        assertThat(response.<String>get("$.paymentReference")).matches("PAY-[0-9A-Z]{12}");
        assertThat(response.<String>get("$.sourceAccountId")).isEqualTo(source.toString());
        assertThat(response.<String>get("$.destinationAccountId")).isEqualTo(destination.toString());
        assertThat(response.body()).contains("\"amount\":200.00");
        assertThat(response.<String>get("$.completedAt")).isNotNull();
        assertThat(response.<String>get("$.failureCode")).isNull();
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(payments.history(response.id()))
                .containsExactly("INITIATED", "VALIDATING", "PROCESSING", "COMPLETED");
        assertThat(database.attempts(response.id()))
                .containsExactly("ACCOUNT_VALIDATION SUCCEEDED", "FRAUD_ASSESSMENT SUCCEEDED",
                        "LEDGER_TRANSFER SUCCEEDED");
    }

    @Test
    void doesNotExposeInternalDetails() {
        Response response = payments.pay(newKey(), body(source, destination, "200"));

        assertThat(response.body()).doesNotContainIgnoringCase("ledger").doesNotContainIgnoringCase("lease")
                .doesNotContainIgnoringCase("retry").doesNotContainIgnoringCase("version");
    }

    @ParameterizedTest
    @CsvSource({"0", "-5", "10.001", "100000000000000000"})
    void rejectsInvalidAmountWithoutStoringAnything(String amount) {
        payments.pay(newKey(), body(source, destination, amount)).assertProblem(400, "INVALID_AMOUNT");

        assertNothingWasStoredOrCalled();
    }

    @Test
    void rejectsSameAccount() {
        payments.pay(newKey(), body(source, source, "10")).assertProblem(400, "SAME_ACCOUNT_TRANSFER");

        assertNothingWasStoredOrCalled();
    }

    @Test
    void rejectsUnsupportedCurrency() {
        payments.pay(newKey(), body(source, destination, "10").replace("USD", "EUR"))
                .assertProblem(400, "UNSUPPORTED_CURRENCY");

        assertNothingWasStoredOrCalled();
    }

    @Test
    void requiresIdempotencyKey() {
        Response response = payments.perform(post("/api/v1/payments").contentType(MediaType.APPLICATION_JSON)
                .content(body(source, destination, "10")));

        response.assertProblem(400, "INVALID_PAYMENT_REQUEST");
        assertThat(response.<String>get("$.errors[0].field")).isEqualTo("Idempotency-Key");
        payments.pay("not a valid key", body(source, destination, "10"))
                .assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    @Test
    void namesEveryInvalidField() {
        Response response = payments.pay(newKey(), "{\"description\": \"a\\u0007b\"}");

        response.assertProblem(400, "INVALID_PAYMENT_REQUEST");
        assertThat(response.<List<String>>get("$.errors[*].field")).containsExactly(
                "amount", "currency", "description", "destinationAccountId", "sourceAccountId");
        payments.pay(newKey(), "{").assertProblem(400, "INVALID_PAYMENT_REQUEST");
        payments.pay(newKey(), "{\"fee\": 1}").assertProblem(400, "INVALID_PAYMENT_REQUEST");
    }

    @Test
    void rejectsMissingSourceAccount() {
        accounts.hasNoAccount(source);

        assertRejectedBeforeTheLedger(404, "ACCOUNT_NOT_FOUND", source);
    }

    @Test
    void rejectsMissingDestinationAccount() {
        accounts.hasNoAccount(destination);

        assertRejectedBeforeTheLedger(404, "ACCOUNT_NOT_FOUND", destination);
    }

    @Test
    void rejectsFrozenSourceAccount() {
        accounts.hasAccount(source, "FROZEN", "USD");

        assertRejectedBeforeTheLedger(422, "ACCOUNT_FROZEN", source);
    }

    @Test
    void rejectsFrozenDestinationAccount() {
        accounts.hasAccount(destination, "FROZEN", "USD");

        assertRejectedBeforeTheLedger(422, "ACCOUNT_FROZEN", destination);
    }

    @Test
    void rejectsAccountWithAnotherCurrency() {
        accounts.hasAccount(destination, "ACTIVE", "EUR");

        assertRejectedBeforeTheLedger(422, "CURRENCY_MISMATCH", destination);
    }

    @Test
    void rejectsPaymentThatTheLedgerRefuses() {
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));

        Response response = payments.pay(newKey(), body(source, destination, "2000"));

        response.assertProblem(422, "INSUFFICIENT_FUNDS");
        assertThat(response.location()).endsWith("/api/v1/payments/" + response.get("$.payment.id"));
        assertThat(response.<String>get("$.payment.status")).isEqualTo("REJECTED");
        assertThat(ledger.transfersFrom(source)).isZero();
        assertThat(payments.history(response.get("$.payment.id")))
                .containsExactly("INITIATED", "VALIDATING", "PROCESSING", "REJECTED");
    }

    @Test
    void failsPaymentThatTheLedgerConsidersInvalid() {
        ledger.failNext(new Fault.Problem(400, "VALIDATION_FAILED"));

        Response response = payments.pay(newKey(), body(source, destination, "10"));

        response.assertProblem(502, "LEDGER_REQUEST_INVALID");
        assertThat(response.<String>get("$.payment.status")).isEqualTo("FAILED");
    }

    @Test
    void keepsPaymentForLaterWhenTheAccountServiceIsUnavailable() {
        accounts.isUnavailableFor(destination);

        Response response = payments.pay(newKey(), body(source, destination, "10"));

        response.assertStatus(202, "RETRY_SCHEDULED");
        assertThat(response.location()).endsWith("/api/v1/payments/" + response.id());
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(payments.read("/api/v1/payments/{id}/history", response.id())
                .<List<String>>get("$[*].reasonCode")).last().isEqualTo("ACCOUNT_SERVICE_UNAVAILABLE");
    }

    @Test
    void keepsPaymentForLaterWhenTheLedgerCannotProcessIt() {
        ledger.failNext(new Fault.Problem(503, "LEDGER_BUSY"));

        payments.pay(newKey(), body(source, destination, "10")).assertStatus(202, "RETRY_SCHEDULED");

        assertThat(ledger.transfersFrom(source)).isZero();
    }

    @Test
    void sendsOneCorrelationIdEverywhere() {
        Response response = payments.send(post("/api/v1/payments").header("Idempotency-Key", newKey())
                .header("X-Correlation-Id", "checkout-42"), body(source, destination, "10"));

        assertThat(response.correlationId()).isEqualTo("checkout-42");
        assertThat(ledger.postingRequestsFor(source).getFirst().correlationId()).isEqualTo("checkout-42");
        assertThat(payments.read("/api/v1/payments/{id}/history", response.id())
                .<List<String>>get("$[*].correlationId")).containsOnly("checkout-42");
        assertThat(payments.send(post("/api/v1/payments").header("X-Correlation-Id", "bad\u0007id"), "{}")
                .correlationId()).matches("[0-9a-f-]{36}");
    }

    private void assertRejectedBeforeTheLedger(int status, String code, UUID account) {
        Response response = payments.pay(newKey(), body(source, destination, "10"));

        response.assertProblem(status, code);
        assertThat(response.<String>get("$.detail")).contains(account.toString());
        assertThat(response.<String>get("$.payment.status")).isEqualTo("REJECTED");
        assertThat(response.<String>get("$.payment.failureCode")).isEqualTo(code);
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
    }

    private void assertNothingWasStoredOrCalled() {
        assertThat(payments.read("/api/v1/payments?accountId={id}", source).<Integer>get("$.totalElements")).isZero();
        assertThat(accounts.requestsFor(source)).isZero();
    }
}
