package com.payengine.payment.client;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.web.client.RestClient;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@WireMockTest
class AccountClientTest {

    private static final UUID ID = UUID.randomUUID();

    private AccountClient client;

    static Stream<ResponseDefinitionBuilder> unusableResponses() {
        return Stream.of(
                aResponse().withStatus(500),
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
        client = clientFor(server.getHttpBaseUrl());
    }

    @Test
    void readsAccountAndIgnoresOtherFields() {
        respondWith(okJson("""
                {"id": "%s", "currency": "USD", "status": "ACTIVE", "addedLater": true}
                """.formatted(ID)));

        assertThat(client.get(ID).value()).isEqualTo(new ExternalAccount(ID, "USD", "ACTIVE"));
    }

    @Test
    void reportsMissingAccount() {
        respondWith(notFound().withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\": 404, \"code\": \"ACCOUNT_NOT_FOUND\"}"));

        ServiceResult<ExternalAccount> result = client.get(ID);

        assertThat(result.outcome()).isEqualTo(CallOutcome.REJECTED);
        assertThat(result.errorCode()).isEqualTo("ACCOUNT_NOT_FOUND");
    }

    @ParameterizedTest
    @MethodSource("unusableResponses")
    void treatsEveryOtherAnswerAsUnavailable(ResponseDefinitionBuilder response) {
        respondWith(response);

        assertThat(client.get(ID).outcome()).isEqualTo(CallOutcome.UNAVAILABLE);
    }

    @Test
    void treatsUnreachableServiceAsUnavailable() {
        assertThat(clientFor("http://localhost:1").get(ID).outcome()).isEqualTo(CallOutcome.UNAVAILABLE);
    }

    private static AccountClient clientFor(String url) {
        return new AccountClient(ServiceClientConfiguration.build(RestClient.builder(), "account-service",
                new ServiceProperties.Endpoint(URI.create(url), Duration.ofSeconds(30), Duration.ofSeconds(30))));
    }

    private static void respondWith(ResponseDefinitionBuilder response) {
        stubFor(get(urlEqualTo("/api/v1/accounts/" + ID)).willReturn(response));
    }
}
