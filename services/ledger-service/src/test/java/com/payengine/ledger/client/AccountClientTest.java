package com.payengine.ledger.client;

import java.time.Duration;
import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@WireMockTest
class AccountClientTest {

    private static final UUID ID = UUID.randomUUID();

    private String url;

    private AccountClient client;

    static java.util.stream.Stream<ResponseDefinitionBuilder> unusableResponses() {
        return java.util.stream.Stream.of(
                aResponse().withStatus(500),
                aResponse().withStatus(503),
                aResponse().withStatus(400),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                okJson("not json"),
                aResponse().withStatus(200),
                okJson("{\"id\": \"" + UUID.randomUUID() + "\", \"status\": \"ACTIVE\"}"),
                // A wrong base URL also produces a 404, but says nothing about the account.
                notFound());
    }

    @BeforeEach
    void createClient(WireMockRuntimeInfo server) {
        url = server.getHttpBaseUrl();
        // Long enough for the first request on a busy machine.
        client = clientWithReadTimeout(Duration.ofSeconds(30));
    }

    @Test
    void readsAccountAndIgnoresOtherFields() {
        respondWith(okJson("""
                {"id": "%s", "currency": "USD", "status": "ACTIVE", "addedLater": true}
                """.formatted(ID)));

        assertThat(client.get(ID)).isEqualTo(new ExternalAccount(ID, "USD", "ACTIVE"));
    }

    @Test
    void treatsUnknownStatusAsNotActive() {
        respondWith(okJson("{\"id\": \"" + ID + "\", \"currency\": \"USD\", \"status\": \"CLOSED\"}"));

        assertThat(client.get(ID).isActive()).isFalse();
    }

    @Test
    void reportsMissingAccount() {
        respondWith(notFound().withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\": 404, \"code\": \"ACCOUNT_NOT_FOUND\"}"));

        assertFailsWith(ErrorCode.ACCOUNT_NOT_FOUND);
    }

    @ParameterizedTest
    @MethodSource("unusableResponses")
    void treatsEveryOtherFailureAsUnavailable(ResponseDefinitionBuilder response) {
        respondWith(response);

        assertFailsWith(ErrorCode.ACCOUNT_SERVICE_UNAVAILABLE);
    }

    @Test
    void treatsSlowResponseAsUnavailable() {
        respondWith(okJson("{\"id\": \"" + ID + "\", \"currency\": \"USD\", \"status\": \"ACTIVE\"}")
                .withFixedDelay(2_000));
        client = clientWithReadTimeout(Duration.ofMillis(300));

        assertFailsWith(ErrorCode.ACCOUNT_SERVICE_UNAVAILABLE);
    }

    private AccountClient clientWithReadTimeout(Duration timeout) {
        JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory();
        http.setReadTimeout(timeout);
        return new AccountClient(RestClient.builder().requestFactory(http), url);
    }

    private static void respondWith(ResponseDefinitionBuilder response) {
        stubFor(get(urlEqualTo("/api/v1/accounts/" + ID)).willReturn(response));
    }

    private void assertFailsWith(ErrorCode code) {
        assertThatThrownBy(() -> client.get(ID))
                .isInstanceOfSatisfying(LedgerException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
}
