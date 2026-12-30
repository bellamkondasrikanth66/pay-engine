package com.payengine.payment.verification;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentVerificationIT {

    private static final String SCAN = "/internal/v1/payments/verification";

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private MutableClock clock;

    private Instant start;

    @BeforeEach
    void startNewPeriod() {
        payments.reset();
        clock.advance(Duration.ofHours(1));
        start = clock.instant();
    }

    @Test
    void paymentAndRefundsHaveEverythingThatIdentifiesThemInTheLedger() {
        String id = payments.pay("200").id();
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        payments.refund(id);
        clock.advance(Duration.ofSeconds(1));
        payments.refund(id).assertStatus(201, "COMPLETED");

        Response payment = payments.read(SCAN + "/{id}", id).assertStatus(200, "REFUNDED");

        assertThat(payment.<String>get("$.ledgerReferenceId")).isEqualTo(stored("ledger_reference_id", id));
        assertThat(payment.<String>get("$.ledgerTransactionId")).isEqualTo(stored("ledger_transaction_id", id));
        assertThat(payment.<Integer>get("$.eventSequence")).isEqualTo(6);
        assertThat(payment.<String>get("$.updatedAt")).isEqualTo(clock.instant().toString());
        assertThat(payment.<List<String>>get("$.refunds[*].status")).containsExactly("REJECTED", "COMPLETED");
        assertThat(payment.<List<String>>get("$.refunds[*].originalLedgerTransactionId"))
                .containsOnly(stored("ledger_transaction_id", id));
        assertThat(payment.<String>get("$.refunds[0].ledgerReversalId")).isNull();
        assertThat(payment.<String>get("$.refunds[1].ledgerReversalId")).isNotNull();
        assertThat(payment.body()).doesNotContain("Payment for services", "Customer requested", "failureReason",
                "idempotency", "lease", "fraud");
    }

    @Test
    void scanByCreationReturnsEachPaymentOnceAlthoughPaymentsChange() {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(payments.pay("10").id());
            clock.advance(Duration.ofSeconds(1));
        }
        Instant end = clock.instant();

        List<String> found = new ArrayList<>();
        String cursor = "";
        while (cursor != null) {
            Response page = scan("CREATED", end, cursor);
            found.addAll(page.get("$.payments[*].id"));
            cursor = page.get("$.nextCursor");
            payments.refund(expected.getFirst());
            payments.pay("10");
        }

        assertThat(found).containsExactlyElementsOf(expected);
    }

    @Test
    void scanByUpdateFindsWhatChanged() {
        String unchanged = payments.pay("10").id();
        String refunded = payments.pay("10").id();
        clock.advance(Duration.ofMinutes(5));
        start = clock.instant();
        payments.refund(refunded);
        clock.advance(Duration.ofSeconds(1));

        assertThat(scan("UPDATED", clock.instant(), "").<List<String>>get("$.payments[*].id"))
                .contains(refunded).doesNotContain(unchanged);
        assertThat(scan("CREATED", clock.instant(), "").<List<String>>get("$.payments[*].id")).isEmpty();
    }

    @Test
    void paymentIsFoundByEveryPostingItKnows() {
        String id = payments.pay("200").id();
        payments.refund(id);
        Response payment = payments.read(SCAN + "/{id}", id);

        for (String parameter : List.of("referenceId=" + payment.get("$.ledgerReferenceId"),
                "transactionId=" + payment.get("$.ledgerTransactionId"),
                "referenceId=" + payment.get("$.refunds[0].ledgerReferenceId"),
                "transactionId=" + payment.get("$.refunds[0].ledgerReversalId"))) {
            assertThat(payments.read(SCAN + "/claims?" + parameter).<List<String>>get("$[*].id")).containsExactly(id);
        }
        assertThat(payments.read(SCAN + "/claims?referenceId={id}", UUID.randomUUID()).body()).isEqualTo("[]");
    }

    @Test
    void unknownPaymentIsNotFound() {
        payments.read(SCAN + "/{id}", UUID.randomUUID()).assertProblem(404, "PAYMENT_NOT_FOUND");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            SCAN + "                                                   | to",
            SCAN + "?to=2026-01-01T00:00:00Z&from=2026-01-02T00:00:00Z | to",
            SCAN + "?to=2026-01-01T00:00:00Z&size=0                    | size",
            SCAN + "?to=2026-01-01T00:00:00Z&by=NAME                   | by",
            SCAN + "?to=2026-01-01T00:00:00Z&after=nonsense            | after",
            SCAN + "/claims                                            | referenceId"
    })
    void invalidRequestsAreRefused(String path, String field) {
        Response response = payments.read(path);

        response.assertProblem(400, "INVALID_PAYMENT_REQUEST");
        assertThat(response.<String>get("$.errors[0].field")).isEqualTo(field);
    }

    private Response scan(String by, Instant to, String cursor) {
        String path = SCAN + "?by={by}&from={from}&to={to}&size=2";
        Response page = cursor.isEmpty() ? payments.read(path, by, start, to)
                : payments.read(path + "&after={after}", by, start, to, cursor);
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        return page;
    }

    private String stored(String column, String paymentId) {
        return database.valueOf(column, "payments", paymentId, UUID.class).toString();
    }
}
