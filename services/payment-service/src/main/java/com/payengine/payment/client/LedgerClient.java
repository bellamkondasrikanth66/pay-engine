package com.payengine.payment.client;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Calls the ledger service once per method call and reports what the answer proves. Only
 * errors that the ledger documents as having no effect are reported that way. Everything
 * else is {@link CallOutcome#UNKNOWN}. Must not run while a transaction is open.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class LedgerClient {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final RestClient http;

    public LedgerClient(RestClient ledgerServiceHttp) {
        this.http = ledgerServiceHttp;
    }

    public ServiceResult<LedgerTransaction> transfer(String idempotencyKey, TransferCommand command) {
        return post(() -> http.post().uri("/internal/v1/ledger/transfers")
                .header(IDEMPOTENCY_KEY, idempotencyKey)
                .body(command)
                .retrieve().body(LedgerTransaction.class));
    }

    public ServiceResult<LedgerTransaction> reverse(String idempotencyKey, UUID transactionId,
            ReversalCommand command) {
        return post(() -> http.post().uri("/internal/v1/ledger/transactions/{id}/reverse", transactionId)
                .header(IDEMPOTENCY_KEY, idempotencyKey)
                .body(command)
                .retrieve().body(LedgerTransaction.class));
    }

    /** {@code NOT_FOUND} means "not committed so far". A request that is still running may commit later. */
    public ServiceResult<LedgerTransaction> findByReference(UUID referenceId) {
        try {
            LedgerTransaction transaction = http.get().uri("/internal/v1/ledger/postings/{id}", referenceId)
                    .retrieve().body(LedgerTransaction.class);
            return isUsable(transaction) ? ServiceResult.succeeded(200, transaction) : unavailable(200);
        }
        catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            return status == 404 && "TRANSACTION_NOT_FOUND".equals(ServiceFailures.codeOf(ex))
                    ? ServiceResult.unsuccessful(CallOutcome.NOT_FOUND, status, null, null)
                    : unavailable(status);
        }
        catch (RestClientException ex) {
            return unavailable(null);
        }
    }

    private static ServiceResult<LedgerTransaction> post(Supplier<LedgerTransaction> request) {
        try {
            LedgerTransaction transaction = request.get();
            return isUsable(transaction)
                    ? ServiceResult.succeeded(201, transaction)
                    : unknown(null, "LEDGER_RESPONSE_UNUSABLE");
        }
        catch (RestClientResponseException ex) {
            return interpret(ex.getStatusCode().value(), ServiceFailures.codeOf(ex), ServiceFailures.detailOf(ex));
        }
        catch (RestClientException ex) {
            return ServiceFailures.neverSent(ex) ? unavailable(null) : unknown(null, "LEDGER_RESPONSE_LOST");
        }
    }

    private static ServiceResult<LedgerTransaction> interpret(int status, String code, String detail) {
        CallOutcome outcome = switch (code) {
            case "INSUFFICIENT_FUNDS", "ACCOUNT_FROZEN", "BALANCE_LIMIT_EXCEEDED", "ACCOUNT_NOT_FOUND",
                    "LEDGER_ACCOUNT_NOT_FOUND" -> CallOutcome.REJECTED;
            case "INVALID_AMOUNT", "UNSUPPORTED_CURRENCY", "SAME_ACCOUNT_TRANSFER", "VALIDATION_FAILED",
                    "MALFORMED_REQUEST" -> CallOutcome.INVALID_REQUEST;
            case "IDEMPOTENCY_CONFLICT", "DUPLICATE_REFERENCE", "ALREADY_REVERSED", "REVERSAL_NOT_ALLOWED",
                    "TRANSACTION_NOT_FOUND" -> CallOutcome.CONFLICT;
            case "ACCOUNT_SERVICE_UNAVAILABLE", "LEDGER_BUSY" -> CallOutcome.UNAVAILABLE;
            default -> CallOutcome.UNKNOWN;
        };
        return outcome == CallOutcome.UNKNOWN
                ? unknown(status, code.isEmpty() ? "LEDGER_RESPONSE_UNUSABLE" : code)
                : ServiceResult.unsuccessful(outcome, status, code,
                        detail == null ? "The ledger refused the request." : detail);
    }

    private static boolean isUsable(LedgerTransaction transaction) {
        return transaction != null && transaction.id() != null;
    }

    private static ServiceResult<LedgerTransaction> unavailable(Integer status) {
        return ServiceResult.unsuccessful(CallOutcome.UNAVAILABLE, status, "LEDGER_SERVICE_UNAVAILABLE",
                "The ledger service could not be reached.");
    }

    private static ServiceResult<LedgerTransaction> unknown(Integer status, String code) {
        return ServiceResult.unsuccessful(CallOutcome.UNKNOWN, status, code,
                "The ledger's answer does not show whether the money moved.");
    }
}
