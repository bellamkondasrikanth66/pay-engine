package com.payengine.payment.client;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.web.client.RestClient;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

@WireMockTest
class LedgerClientTest {

    private static final UUID SOURCE = UUID.randomUUID();

    private static final UUID DESTINATION = UUID.randomUUID();

    private static final UUID REFERENCE = UUID.randomUUID();

    private static final TransferCommand TRANSFER = new TransferCommand(SOURCE, DESTINATION,
            new BigDecimal("200.00"), "USD", REFERENCE, "Rent");

    private String url;

    private LedgerClient client;

    static Stream<ResponseDefinitionBuilder> answersThatProveNothing() {
        return Stream.of(
                aResponse().withStatus(500).withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"status\": 500, \"code\": \"INTERNAL_ERROR\"}"),
                // Errors without a ledger code may come from a proxy that did forward the request.
                aResponse().withStatus(503),
                aResponse().withStatus(504),
                aResponse().withStatus(404),
                aResponse().withStatus(422).withBody("not json"),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                aResponse().withFault(Fault.EMPTY_RESPONSE),
                okJson("not json"),
                aResponse().withStatus(201));
    }

    @BeforeEach
    void createClient(WireMockRuntimeInfo server) {
        url = server.getHttpBaseUrl();
        client = clientFor(url, Duration.ofSeconds(30));
    }

    @Test
    void sendsTheDocumentedTransferRequest() {
        stubFor(post(anyUrl()).willReturn(okJson(transaction("TRANSFER", "200.00", SOURCE, DESTINATION))
                .withStatus(201)));

        ServiceResult<LedgerTransaction> result;
        try (CorrelationId.Scope scope = CorrelationId.use("request-1")) {
            result = client.transfer("key-1", TRANSFER);
        }

        assertThat(result.succeeded()).isTrue();
        assertThat(isExpectedTransfer(result.value())).isTrue();
        verify(1, postRequestedFor(urlEqualTo("/internal/v1/ledger/transfers"))
                .withHeader("Idempotency-Key", equalTo("key-1"))
                .withHeader("X-Correlation-Id", equalTo("request-1"))
                .withRequestBody(equalToJson("""
                        {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 200.00,
                         "currency": "USD", "referenceId": "%s", "description": "Rent"}
                        """.formatted(SOURCE, DESTINATION, REFERENCE))));
    }

    @Test
    void sendsTheDocumentedReversalRequest() {
        UUID original = UUID.randomUUID();
        stubFor(post(anyUrl()).willReturn(okJson(transaction("REVERSAL", "200.00", DESTINATION, SOURCE))
                .withStatus(201)));

        assertThat(client.reverse("key-2", original, new ReversalCommand(REFERENCE, "Refund")).succeeded()).isTrue();

        verify(1, postRequestedFor(urlEqualTo("/internal/v1/ledger/transactions/" + original + "/reverse"))
                .withHeader("Idempotency-Key", equalTo("key-2"))
                .withRequestBody(equalToJson(
                        "{\"referenceId\": \"%s\", \"description\": \"Refund\"}".formatted(REFERENCE))));
    }

    @ParameterizedTest
    @CsvSource({
            "422, INSUFFICIENT_FUNDS, REJECTED",
            "422, ACCOUNT_FROZEN, REJECTED",
            "422, BALANCE_LIMIT_EXCEEDED, REJECTED",
            "404, ACCOUNT_NOT_FOUND, REJECTED",
            "404, LEDGER_ACCOUNT_NOT_FOUND, REJECTED",
            "400, INVALID_AMOUNT, INVALID_REQUEST",
            "400, VALIDATION_FAILED, INVALID_REQUEST",
            "409, IDEMPOTENCY_CONFLICT, CONFLICT",
            "409, DUPLICATE_REFERENCE, CONFLICT",
            "409, ALREADY_REVERSED, CONFLICT",
            "404, TRANSACTION_NOT_FOUND, CONFLICT",
            "503, ACCOUNT_SERVICE_UNAVAILABLE, UNAVAILABLE",
            "503, LEDGER_BUSY, UNAVAILABLE"
    })
    void interpretsDocumentedErrors(int status, String code, CallOutcome expected) {
        stubFor(post(anyUrl()).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\": %d, \"code\": \"%s\", \"detail\": \"Why\"}".formatted(status, code))));

        ServiceResult<LedgerTransaction> result = client.transfer("key", TRANSFER);

        assertThat(result.outcome()).isEqualTo(expected);
        assertThat(result.httpStatus()).isEqualTo(status);
        assertThat(result.errorCode()).isEqualTo(code);
        assertThat(result.message()).isEqualTo("Why");
    }

    @ParameterizedTest
    @MethodSource("answersThatProveNothing")
    void treatsEveryOtherAnswerAsUnknownAndNeverRetries(ResponseDefinitionBuilder response) {
        stubFor(post(anyUrl()).willReturn(response));

        assertThat(client.transfer("key", TRANSFER).outcome()).isEqualTo(CallOutcome.UNKNOWN);
        verify(1, postRequestedFor(anyUrl()));
    }

    @Test
    void timeoutAfterSendingIsUnknown() {
        stubFor(post(anyUrl()).willReturn(okJson("{}").withFixedDelay(2_000)));

        assertThat(clientFor(url, Duration.ofMillis(300)).transfer("key", TRANSFER).outcome())
                .isEqualTo(CallOutcome.UNKNOWN);
    }

    @Test
    void refusedConnectionProvesThatNothingWasSent() {
        assertThat(clientFor("http://localhost:1", Duration.ofSeconds(30)).transfer("key", TRANSFER).outcome())
                .isEqualTo(CallOutcome.UNAVAILABLE);
    }

    @Test
    void looksUpPostingsByReference() {
        stubFor(get(urlEqualTo("/internal/v1/ledger/postings/" + REFERENCE))
                .willReturn(okJson(transaction("TRANSFER", "200.00", SOURCE, DESTINATION))));

        assertThat(isExpectedTransfer(client.findByReference(REFERENCE).value())).isTrue();
    }

    @Test
    void distinguishesMissingPostingFromFailedLookup() {
        stubFor(get(anyUrl()).willReturn(notFound().withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\": 404, \"code\": \"TRANSACTION_NOT_FOUND\"}")));
        assertThat(client.findByReference(REFERENCE).outcome()).isEqualTo(CallOutcome.NOT_FOUND);

        stubFor(get(anyUrl()).willReturn(notFound()));
        assertThat(client.findByReference(REFERENCE).outcome()).isEqualTo(CallOutcome.UNAVAILABLE);
    }

    @Test
    void recognisesPostingsWithOtherDetails() {
        for (String other : new String[] {
                transaction("DEPOSIT", "200.00", SOURCE, DESTINATION),
                transaction("TRANSFER", "200.01", SOURCE, DESTINATION),
                transaction("TRANSFER", "200.00", DESTINATION, SOURCE),
                transaction("TRANSFER", "200.00", SOURCE, UUID.randomUUID()),
                transaction("TRANSFER", "200.00", SOURCE, DESTINATION).replace("USD", "EUR"),
                transaction("TRANSFER", "200.00", SOURCE, DESTINATION)
                        .replace(REFERENCE.toString(), UUID.randomUUID().toString())}) {
            stubFor(get(anyUrl()).willReturn(okJson(other)));

            assertThat(isExpectedTransfer(client.findByReference(REFERENCE).value())).as(other).isFalse();
        }
    }

    private static boolean isExpectedTransfer(LedgerTransaction transaction) {
        return transaction.isTransfer(REFERENCE, SOURCE, DESTINATION, Money.ofPayment(new BigDecimal("200")),
                Currency.USD);
    }

    private static String transaction(String type, String amount, UUID debited, UUID credited) {
        return """
                {"id": "%s", "referenceId": "%s", "type": "%s", "amount": %s, "currency": "USD", "addedLater": 1,
                 "reversalOf": null, "entries": [
                   {"accountId": "%s", "accountCode": null, "entryType": "DEBIT", "amount": %s},
                   {"accountId": "%s", "accountCode": null, "entryType": "CREDIT", "amount": %s}]}
                """.formatted(UUID.randomUUID(), REFERENCE, type, amount, debited, amount, credited, amount);
    }

    private static LedgerClient clientFor(String url, Duration responseTimeout) {
        return new LedgerClient(ServiceClientConfiguration.build(RestClient.builder(), "ledger-service",
                new ServiceProperties.Endpoint(URI.create(url), Duration.ofSeconds(30), responseTimeout)));
    }
}
