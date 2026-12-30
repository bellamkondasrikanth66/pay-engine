package com.payengine.payment.support;

import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/** Answers like the real account service. Each account ID is stubbed separately. */
public class AccountServiceStub {

    private final WireMockServer server;

    AccountServiceStub(WireMockServer server) {
        this.server = server;
    }

    public UUID openAccount() {
        UUID id = UUID.randomUUID();
        hasAccount(id, "ACTIVE", "USD");
        return id;
    }

    public void hasAccount(UUID id, String status, String currency) {
        stub(id, okJson("""
                {"id": "%s", "accountNumber": "PE000000000001", "customerId": "%s", "accountType": "CHECKING",
                 "currency": "%s", "status": "%s", "createdAt": "2026-01-01T00:00:00Z",
                 "updatedAt": "2026-01-01T00:00:00Z"}
                """.formatted(id, UUID.randomUUID(), currency, status)));
    }

    public void hasNoAccount(UUID id) {
        stub(id, aResponse().withStatus(404).withHeader("Content-Type", "application/problem+json").withBody("""
                {"title": "Account not found", "status": 404, "code": "ACCOUNT_NOT_FOUND"}
                """));
    }

    public void isUnavailableFor(UUID id) {
        stub(id, aResponse().withStatus(503));
    }

    public int requestsFor(UUID id) {
        return server.countRequestsMatching(getRequestedFor(urlEqualTo(path(id))).build()).getCount();
    }

    private void stub(UUID id, ResponseDefinitionBuilder response) {
        server.stubFor(get(urlEqualTo(path(id))).willReturn(response));
    }

    private static String path(UUID id) {
        return "/api/v1/accounts/" + id;
    }
}
