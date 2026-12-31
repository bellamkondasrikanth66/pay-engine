package com.payengine.account.demo;

import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

/** One simulated server for everything that the account service calls, with the answers of a healthy application. */
class OtherServices {

    static final String WORKSPACES = "/internal/v1/workspaces/.*";

    static final String DEPOSITS = "/internal/v1/ledger/deposits";

    static final String PAYMENTS = "/api/v1/payments";

    static final String NOTIFICATIONS = "/api/v1/notifications";

    private final WireMockServer server;

    OtherServices(WireMockServer server) {
        this.server = server;
    }

    void work() {
        server.resetAll();
        server.stubFor(any(urlPathMatching(WORKSPACES)).willReturn(aResponse().withStatus(204)));
        server.stubFor(post(urlPathMatching("/internal/v1/ledger/.*")).willReturn(json(201, "{}")));
        String completed = "\"status\": \"COMPLETED\", \"completedAt\": \"2027-01-01T00:00:00Z\"";
        paymentsHave("[0-9]+\\.[0-9]+", json(201, payment(completed)));
        paymentsHave("5000.00", json(202, payment("\"status\": \"FRAUD_REVIEW\", \"completedAt\": null")));
        paymentsHave("2500.00|10000.00", json(422, "{\"status\": 422, \"payment\": "
                + payment("\"status\": \"REJECTED\", \"completedAt\": null") + "}"));
        server.stubFor(post(urlPathMatching("/api/v1/payments/.*/refund"))
                .willReturn(json(201, "{\"status\": \"COMPLETED\"}")));
        notificationsAre(15);
        server.stubFor(patch(urlPathMatching("/api/v1/notifications/.*/read")).willReturn(json(200, "{}")));
    }

    void fail(String path, ResponseDefinitionBuilder failure) {
        server.stubFor(any(urlPathMatching(path)).willReturn(failure));
    }

    void refuseToRemove() {
        server.stubFor(delete(urlPathMatching(WORKSPACES)).willReturn(aResponse().withStatus(409)));
    }

    void notificationsAre(int count) {
        String[] types = {"PAYMENT_REJECTED", "PAYMENT_REJECTED", "PAYMENT_HELD_FOR_REVIEW", "REFUND_RECEIVED",
                "PAYMENT_RECEIVED"};
        String content = IntStream.range(0, count).mapToObj(i -> "{\"id\": \"" + UUID.randomUUID() + "\", \"type\": \""
                + (i < types.length ? types[i] : "PAYMENT_COMPLETED") + "\", \"readAt\": null}")
                .collect(Collectors.joining(", "));
        server.stubFor(get(urlPathMatching(NOTIFICATIONS)).willReturn(json(200, "{\"content\": [" + content + "]}")));
    }

    int requests(String method, String path, UUID workspace) {
        return (int) server.findAll(anyRequestedFor(urlPathMatching(path))
                .withHeader("X-Workspace-Id", equalTo(workspace.toString()))).stream()
                .filter(request -> request.getMethod().getName().equals(method)).count();
    }

    private void paymentsHave(String amounts, ResponseDefinitionBuilder answer) {
        server.stubFor(post(urlPathMatching(PAYMENTS))
                .withRequestBody(matchingJsonPath("$[?(@.amount =~ /" + amounts + "/)]")).willReturn(answer));
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
    }

    private static String payment(String state) {
        return "{\"id\": \"3f0c0e0e-0000-4000-8000-000000000001\", " + state + "}";
    }
}
