package com.payengine.gateway.route;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovedEndpointsTest {

    private static final String ID = "0b0f2c1e-7f43-4a7e-9d7b-2f0d6b1f7a11";

    /** Whoever changes the list has to change this test too, and so has to think about it twice. */
    @Test
    void nothingElseIsReachable() {
        assertThat(ApprovedEndpoints.ALL).extracting(ApprovedEndpoint::toString).containsExactlyInAnyOrder(
                "POST /api/v1/customers", "GET /api/v1/customers/{id}",
                "POST /api/v1/accounts", "GET /api/v1/accounts", "GET /api/v1/accounts/{id}",
                "GET /api/v1/simulations", "GET /api/v1/simulations/{scenario}",
                "GET /api/v1/simulations/{scenario}/recording", "POST /api/v1/simulations/{scenario}/runs",
                "GET /api/v1/simulation-runs", "GET /api/v1/simulation-runs/{id}",
                "POST /api/v1/payments", "GET /api/v1/payments", "GET /api/v1/payments/summary",
                "GET /api/v1/payments/timeline", "GET /api/v1/payments/{id}", "GET /api/v1/payments/{id}/history",
                "POST /api/v1/payments/{id}/refund", "GET /api/v1/payments/{id}/refunds", "GET /api/v1/refunds/{id}",
                "GET /api/v1/ledger/balances", "GET /api/v1/ledger/accounts/{id}/balance",
                "GET /api/v1/ledger/accounts/{id}/entries",
                "GET /api/v1/ledger/transactions/{id}",
                "GET /api/v1/fraud/summary", "GET /api/v1/fraud/alerts", "GET /api/v1/fraud/alerts/{id}",
                "GET /api/v1/notifications", "GET /api/v1/notifications/summary", "GET /api/v1/notifications/{id}",
                "GET /api/v1/notifications/accounts/{id}", "PATCH /api/v1/notifications/{id}/read",
                "GET /api/v1/reconciliation/summary");
    }

    @Test
    void normalPathsAreRecognised() {
        assertThat(ApprovedEndpoints.methodsFor("/api/v1/payments")).hasSize(2);
        assertThat(ApprovedEndpoints.methodsFor("/api/v1/payments/" + ID)).hasSize(1);
        assertThat(ApprovedEndpoints.methodsFor("/api/v1/payments/" + ID.toUpperCase())).hasSize(1);
        assertThat(ApprovedEndpoints.methodsFor("/api/v1/simulations/high-value-payment/runs")).hasSize(1);
    }

    /** The gateway and a service must never read the same path differently. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/payments/", "//api/v1/payments", "/api/v1/payments;a=b", "/api/v1/%70ayments",
            "/api/v1/payments/../reviews", "/api/v1/payments/%2e%2e/reviews", "/api/v1/payments/" + ID + "%2Frefund",
            "/api/v1/payments/" + ID + "/", "/api/v1/payments/" + ID + ";x", "/api/v1/payments/1-1-1-1-1",
            "/api/v1/payments/" + ID + "\n", "/api/v1/payments/export", "/API/V1/PAYMENTS", "/api/v1x/payments",
            "/api/v1/fraudxsummary", "/api/v1/simulations/", "/api/v1/simulations/a--b", "/api/v1/simulations/a.b",
            "/api/v1/simulations/../customers", "/api/v1/simulations/-a", "/api/v1/simulations/Lost-Response",
            "/api/v1/simulations/a-b-c-d-e", "/api/v1/simulations/lost-response/runs/" + ID})
    void unusualSpellingsAreNot(String path) {
        assertThat(ApprovedEndpoints.methodsFor(path)).isEmpty();
    }
}
