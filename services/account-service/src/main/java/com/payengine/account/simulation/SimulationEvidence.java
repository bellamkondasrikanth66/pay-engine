package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What a run has observed. Everything in it comes from an answer of a service. Lists are empty as
 * long as nothing is known.
 */
@Schema(description = "What the run has observed. Everything in it comes from an answer of a service")
record SimulationEvidence(
        @Schema(description = "Null if the scenario uses no accounts", nullable = true) Party source,
        @Schema(nullable = true) Party destination,
        List<Balances> balances,
        List<SentRequest> requests,
        List<PaymentRecord> payments,
        @Schema(description = "Transfers and reversals of the two accounts, oldest first. Each has one debit and one "
                + "credit entry. The initial deposit is not included") List<LedgerRecord> ledgerTransactions,
        List<Expectation> expectations,
        @Schema(description = "What was examined, and what was not") List<String> notes) {

    SimulationEvidence {
        balances = copy(balances);
        requests = copy(requests);
        payments = copy(payments);
        ledgerTransactions = copy(ledgerTransactions);
        expectations = copy(expectations);
        notes = copy(notes);
    }

    static SimulationEvidence nothing() {
        return new SimulationEvidence(null, null, null, null, null, null, null, null);
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }

    record Party(UUID accountId, String name, @Schema(example = "PE048213977105") String accountNumber) {
    }

    record Balances(
            @Schema(example = "After the payment") String moment,
            @Schema(example = "250.00") BigDecimal source,
            @Schema(example = "0.00") BigDecimal destination,
            Instant observedAt) {
    }

    record SentRequest(
            int number,
            @Schema(example = "Payment") String action,
            @Schema(example = "201") int httpStatus,
            @Schema(description = "Whether the service recognized it as a repetition") boolean duplicate,
            @Schema(description = "The stable code of a refusal", nullable = true) String code,
            long durationMs,
            Instant sentAt) {
    }

    record PaymentRecord(
            UUID id,
            String reference,
            BigDecimal amount,
            String status,
            @Schema(nullable = true) String failureCode,
            @Schema(nullable = true) UUID ledgerTransactionId,
            Instant createdAt) {
    }

    record LedgerRecord(
            UUID id,
            @Schema(example = "TRANSFER") String type,
            BigDecimal amount,
            @Schema(description = "The transaction that this one reverses", nullable = true) UUID reversalOf,
            Instant createdAt) {
    }

    /** @param outcome says whether the actual value was confirmed, contradicted, or could not be observed */
    record Expectation(String title, String expected, String actual, Outcome outcome) {
    }

    enum Outcome {
        CONFIRMED, CONTRADICTED, NOT_VERIFIED
    }
}
