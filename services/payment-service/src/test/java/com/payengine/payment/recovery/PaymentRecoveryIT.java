package com.payengine.payment.recovery;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.Concurrently;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.LedgerStub.Request;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.payment.workflow.RecoveryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentRecoveryIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private MutableClock clock;

    private UUID source;

    private UUID destination;

    @BeforeEach
    void openAccounts() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
    }

    @AfterEach
    void removeFailures() {
        payments.reset();
    }

    @Test
    void lostResponseIsResolvedWithoutPayingAgain() {
        ledger.failNext(new Fault.LostResponse());
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(payments.history(id)).containsExactly(
                "INITIATED", "VALIDATING", "PROCESSING", "PENDING_CONFIRMATION", "COMPLETED");
        assertThat(database.attempts(id)).containsExactly("ACCOUNT_VALIDATION SUCCEEDED",
                "FRAUD_ASSESSMENT SUCCEEDED", "LEDGER_TRANSFER UNKNOWN", "LEDGER_LOOKUP SUCCEEDED");
    }

    @Test
    void lostRequestIsSentAgainWithTheSameIdentifiersAndContent() {
        ledger.failNext(new Fault.LostRequest());
        ledger.failNext(new Fault.LostRequest());
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();

        recoverAfterRetryDelay();
        assertThat(payments.status(id)).isEqualTo("PENDING_CONFIRMATION");
        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        List<Request> requests = ledger.postingRequestsFor(source);
        assertThat(requests).hasSize(3);
        assertThat(requests).extracting(Request::key).containsOnly(requests.getFirst().key());
        assertThat(requests).extracting(Request::body).containsOnly(requests.getFirst().body());
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void missingPostingIsNotTreatedAsFailureWhileTheRequestIsStillRunning() throws Exception {
        Fault.Delay delay = new Fault.Delay();
        ledger.failNext(delay);
        CompletableFuture<Response> original = CompletableFuture.supplyAsync(this::pay);
        delay.awaitArrival();
        clock.advance(recovery.leaseDuration().plusSeconds(1));

        // The lookup finds nothing, so the same request is sent again and commits first.
        assertThat(worker.recoverDueWork()).isEqualTo(1);
        delay.proceed().countDown();

        original.get(20, TimeUnit.SECONDS).assertStatus(201, "COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(2);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void waitsWhenTheLookupIsUnavailable() {
        ledger.failNext(new Fault.LostResponse());
        String id = pay().id();
        ledger.lookupUnavailable(true);

        recoverAfterRetryDelay();
        assertThat(payments.status(id)).isEqualTo("PENDING_CONFIRMATION");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);

        ledger.lookupUnavailable(false);
        recoverAfterRetryDelay();
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
    }

    @Test
    void continuesAfterCrashDirectlyAfterThePaymentWasStored() {
        database.failWhen("payments", "NEW.status = 'VALIDATING'");
        String id = pay().assertStatus(202, "INITIATED").id();

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void continuesAfterCrashDuringValidation() {
        database.failWhen("payments", "NEW.status = 'PROCESSING'");
        String id = pay().assertStatus(202, "VALIDATING").id();
        assertThat(ledger.postingRequestsFor(source)).isEmpty();

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void continuesAfterCrashBeforeTheRequestReachedTheLedger() {
        // The ledger never sees the request, and the payment stays as it was before sending.
        ledger.failNext(new Fault.LostRequest());
        database.failWhen("payments", "OLD.status = 'PROCESSING'");
        String id = pay().assertStatus(202, "PROCESSING").id();
        assertThat(ledger.transfersFrom(source)).isZero();

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void continuesAfterCrashBetweenLedgerSuccessAndLocalCompletion() {
        database.failWhen("payments", "NEW.status = 'COMPLETED'");
        String id = pay().assertStatus(202, "PROCESSING").id();
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);

        recoverAfterLeaseExpiry();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1);
        assertThat(payments.history(id)).containsExactly(
                "INITIATED", "VALIDATING", "PROCESSING", "PENDING_CONFIRMATION", "COMPLETED");
    }

    @Test
    void leavesWorkAloneUntilItIsDue() {
        ledger.failNext(new Fault.LostResponse());
        String waiting = pay().id();
        database.failWhen("payments", "NEW.status = 'VALIDATING'");
        String leased = pay().id();
        database.stopFailing();

        assertThat(worker.recoverDueWork()).isZero();

        assertThat(payments.status(waiting)).isEqualTo("PENDING_CONFIRMATION");
        assertThat(payments.status(leased)).isEqualTo("INITIATED");
    }

    @Test
    void checksTheAccountsAgainBeforeALaterAttempt() {
        ledger.failNext(new Fault.Problem(503, "LEDGER_BUSY"));
        String id = pay().assertStatus(202, "RETRY_SCHEDULED").id();
        accounts.hasAccount(source, "FROZEN", "USD");

        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("REJECTED");
        assertThat(ledger.transfersFrom(source)).isZero();
    }

    @Test
    void failsOnlyWhenNothingWasEverSentSuccessfully() {
        ledger.failAlways(new Fault.Problem(503, "LEDGER_BUSY"));
        String id = pay().id();

        exhaustAttempts(id);

        Response payment = payments.read("/api/v1/payments/{id}", id).assertStatus(200, "FAILED");
        assertThat(payment.<String>get("$.failureCode")).isEqualTo("LEDGER_BUSY");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1 + recovery.maxAttempts());
    }

    @Test
    void unresolvedPaymentNeedsReviewAndIsNotRetriedAgain() {
        ledger.failNext(new Fault.LostResponse());
        ledger.lookupUnavailable(true);
        String id = pay().id();

        exhaustAttempts(id);

        Response payment = payments.read("/api/v1/payments/{id}", id).assertStatus(200, "MANUAL_REVIEW");
        assertThat(payment.<String>get("$.failureCode")).isEqualTo("LEDGER_OUTCOME_UNKNOWN");
        ledger.lookupUnavailable(false);
        recoverAfterRetryDelay();
        assertThat(payments.status(id)).isEqualTo("MANUAL_REVIEW");
    }

    /** Nothing is known about a payment that was never screened, so it is held and not failed. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "INITIATED  | NEW.status IN ('VALIDATING', 'RETRY_SCHEDULED')",
            "VALIDATING | NEW.fraud_decision IS NOT NULL"
    })
    void crashingWorkersCannotRetryForever(String status, String crash) {
        database.failWhen("payments", crash);
        String id = pay().assertStatus(202, status).id();

        crashUntilAttemptsRunOut(id, status);

        Response payment = payments.read("/api/v1/payments/{id}", id).assertStatus(200, "FRAUD_REVIEW");
        assertThat(payment.<String>get("$.failureCode")).isEqualTo("FRAUD_SCREENING_UNAVAILABLE");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(database.valueOf("fraud_decision", "payments", id, String.class)).isNull();
    }

    @Test
    void approvedPaymentWhoseWorkersCrashBeforeSendingItFailsAndKeepsItsAssessment() {
        database.failWhen("payments", "NEW.status = 'PROCESSING'");
        String id = pay().assertStatus(202, "VALIDATING").id();

        crashUntilAttemptsRunOut(id, "VALIDATING");

        assertThat(payments.status(id)).isEqualTo("FAILED");
        assertThat(ledger.postingRequestsFor(source)).isEmpty();
        assertThat(database.valueOf("fraud_decision", "payments", id, String.class)).isEqualTo("ALLOW");
    }

    @Test
    void paymentWhoseWorkersCrashAfterSendingItNeedsReview() {
        ledger.lookupUnavailable(true);
        database.failWhen("payments", "OLD.status = 'PROCESSING' AND NEW.status NOT IN ('PROCESSING', 'MANUAL_REVIEW')");
        String id = pay().assertStatus(202, "PROCESSING").id();

        crashUntilAttemptsRunOut(id, "PROCESSING");

        assertThat(payments.read("/api/v1/payments/{id}", id).assertStatus(200, "MANUAL_REVIEW")
                .<String>get("$.failureCode")).isEqualTo("LEDGER_OUTCOME_UNKNOWN");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    private void crashUntilAttemptsRunOut(String id, String status) {
        for (int i = 0; i <= recovery.maxAttempts(); i++) {
            assertThat(payments.status(id)).isEqualTo(status);
            clock.advance(recovery.leaseDuration().plusSeconds(1));
            worker.recoverDueWork();
        }
    }

    @ParameterizedTest
    @CsvSource({"422, INSUFFICIENT_FUNDS", "422, ACCOUNT_FROZEN", "400, INVALID_AMOUNT"})
    void refusalNeverOverrulesAnEarlierUnansweredRequest(int status, String code) {
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(status, code));
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();

        // Time proves nothing, so the outcome stays open even after a day.
        clock.advance(Duration.ofDays(1));
        exhaustAttempts(id);

        assertThat(payments.read("/api/v1/payments/{id}", id).assertStatus(200, "MANUAL_REVIEW")
                .<String>get("$.failureCode")).isEqualTo("LEDGER_OUTCOME_UNKNOWN");
        assertThat(ledger.postingRequestsFor(source)).hasSize(1 + recovery.maxAttempts());
        assertThat(payments.history(id)).containsExactly(
                "INITIATED", "VALIDATING", "PROCESSING", "PENDING_CONFIRMATION", "MANUAL_REVIEW");
    }

    @Test
    void commitThatArrivesHoursLateIsStillRecognised() {
        ledger.failNext(new Fault.LostRequest());
        ledger.failAlways(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String id = pay().assertStatus(202, "PENDING_CONFIRMATION").id();
        clock.advance(Duration.ofHours(6));
        worker.recoverDueWork();
        assertThat(payments.status(id)).isEqualTo("PENDING_CONFIRMATION");

        ledger.commitLate(ledger.postingRequestsFor(source).getFirst());
        recoverAfterRetryDelay();

        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
        assertThat(payments.history(id)).doesNotContain("REJECTED", "FAILED");
    }

    @Test
    void refusalIsFinalWhenEveryEarlierRequestCertainlyHadNoEffect() {
        ledger.failNext(new Fault.Problem(503, "LEDGER_BUSY"));
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        String id = pay().assertStatus(202, "RETRY_SCHEDULED").id();

        recoverAfterRetryDelay();

        assertThat(payments.read("/api/v1/payments/{id}", id).assertStatus(200, "REJECTED")
                .<String>get("$.failureCode")).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void postingWithOtherDetailsNeedsReview() {
        ledger.failNext(new Fault.WrongAmount("999.00"));

        Response direct = pay().assertStatus(202, "MANUAL_REVIEW");
        assertThat(direct.<String>get("$.failureCode")).isEqualTo("LEDGER_MISMATCH");

        // The same when recovery discovers it.
        ledger.failNext(new Fault.WrongAmount("999.00"));
        database.failWhen("payments", "OLD.status = 'PROCESSING'");
        String id = pay().id();
        recoverAfterLeaseExpiry();
        assertThat(payments.status(id)).isEqualTo("MANUAL_REVIEW");
    }

    @Test
    void conflictInTheLedgerNeedsReview() {
        ledger.failNext(new Fault.Problem(409, "DUPLICATE_REFERENCE"));

        assertThat(pay().assertStatus(202, "MANUAL_REVIEW").<String>get("$.failureCode"))
                .isEqualTo("DUPLICATE_REFERENCE");
    }

    @Test
    void staleWorkerCannotOverwriteAConfirmedOutcome() throws Exception {
        Fault.Delay delay = new Fault.Delay();
        ledger.failNext(delay);
        // Whatever the original worker learns, it must not be able to store it any more.
        CompletableFuture<Response> original = CompletableFuture.supplyAsync(this::pay);
        delay.awaitArrival();
        clock.advance(recovery.leaseDuration().plusSeconds(1));
        worker.recoverDueWork();
        String id = payments.read("/api/v1/payments?accountId={id}", source).get("$.content[0].id");
        assertThat(payments.status(id)).isEqualTo("COMPLETED");
        List<String> historyBefore = payments.history(id);
        long versionBefore = database.valueOf("version", "payments", id, Long.class);

        delay.proceed().countDown();
        original.get(20, TimeUnit.SECONDS);

        assertThat(payments.history(id)).isEqualTo(historyBefore).last().isEqualTo("COMPLETED");
        assertThat(database.valueOf("version", "payments", id, Long.class)).isEqualTo(versionBefore);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    @Test
    void concurrentWorkersShareTheWorkWithoutDuplicates() throws Exception {
        int count = 30;
        for (int i = 0; i < count; i++) {
            // Half were committed and half never arrived, so both kinds of recovery are needed.
            ledger.failNext(i % 2 == 0 ? new Fault.LostResponse() : new Fault.LostRequest());
            pay().assertStatus(202, "PENDING_CONFIRMATION");
        }
        clock.advance(recovery.initialDelay());

        List<Integer> taken = Concurrently.run(8, i -> worker.recoverDueWork());

        assertThat(taken.stream().mapToInt(Integer::intValue).sum()).isEqualTo(count);
        assertThat(payments.read("/api/v1/payments?accountId={id}&status=COMPLETED", source)
                .<Integer>get("$.totalElements")).isEqualTo(count);
        assertThat(ledger.transfersFrom(source)).isEqualTo(count);
        assertThat(ledger.postingRequestsFor(source)).hasSize(count + count / 2);
        assertThat(database.asOwner().queryForList("SELECT DISTINCT retry_count FROM payments "
                + "WHERE source_account_id = ?", Integer.class, source)).containsExactly(1);
    }

    private Response pay() {
        return payments.pay(newKey(), body(source, destination, "200"));
    }

    private void recoverAfterRetryDelay() {
        clock.advance(recovery.maxDelay());
        worker.recoverDueWork();
    }

    private void recoverAfterLeaseExpiry() {
        database.stopFailing();
        assertThat(worker.recoverDueWork()).isZero();
        clock.advance(recovery.leaseDuration().plus(Duration.ofSeconds(1)));
        assertThat(worker.recoverDueWork()).isEqualTo(1);
    }

    private void exhaustAttempts(String id) {
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            assertThat(payments.status(id)).isIn("PENDING_CONFIRMATION", "RETRY_SCHEDULED");
            recoverAfterRetryDelay();
        }
    }
}
