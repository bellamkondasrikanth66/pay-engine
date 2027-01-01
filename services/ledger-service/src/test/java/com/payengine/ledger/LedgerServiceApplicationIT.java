package com.payengine.ledger;

import java.net.InetAddress;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import com.payengine.workspace.WorkspaceContext;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class LedgerServiceApplicationIT {

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private MockMvc mvc;

    @Test
    void listensOnThisComputerOnly(@Value("${server.address}") InetAddress address) {
        assertThat(address.isLoopbackAddress()).isTrue();
    }

    @Test
    void reportsHealthy() {
        Response health = ledger.read("/actuator/health");

        assertThat(health.status()).isEqualTo(200);
        assertThat(health.<String>get("$.status")).isEqualTo("UP");
    }

    @Test
    void prometheusReadsTheMetricsOfTheProcessAndItsConnections() {
        assertThat(ledger.read("/actuator/prometheus").body()).contains("jvm_memory_used_bytes{area=\"heap\"", "process_cpu_usage",
                "hikaricp_connections_active", "hikaricp_connections_acquire_seconds_bucket", "jvm_gc_memory_allocated_bytes_total",
                "http_server_requests_seconds_bucket");
    }

    @Test
    void aRestartIsNotTheAnswerToAMissingDatabase(@Value("${management.endpoint.health.group.readiness.include}")
            String readiness) {
        assertThat(ledger.read("/actuator/health/liveness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(ledger.read("/actuator/health/readiness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(readiness).contains("db");
    }

    /** The Simulation Lab reads what its payments did. Only the payment service can move money. */
    @Test
    void accountServiceCanReadPostingsButNotTransfer() throws Exception {
        String credentials = "Basic " + Base64.getEncoder().encodeToString(
                "account-service:test-only-0123456789-ACCOUNT_SERVICE_SECRET".getBytes());
        for (String readable : List.of("/internal/v1/ledger/verification/integrity", "/api/v1/ledger/balances"
                + "?accountId=7c9e6679-7425-40de-944b-e07fc1f90ae7")) {
            mvc.perform(get(readable).header("Authorization", credentials)
                    .header("X-Workspace-Id", WorkspaceContext.DEVELOPMENT)).andExpect(status().isOk());
        }
        mvc.perform(post("/internal/v1/ledger/transfers").header("Authorization", credentials)
                .header("X-Workspace-Id", WorkspaceContext.DEVELOPMENT)).andExpect(status().isForbidden());
    }

    @Test
    void describesEveryEndpoint() {
        Response description = ledger.read("/v3/api-docs");

        assertThat(description.<Map<String, Object>>get("$.paths")).containsOnlyKeys(
                "/internal/v1/ledger/accounts",
                "/internal/v1/ledger/deposits",
                "/internal/v1/ledger/transfers",
                "/internal/v1/ledger/transactions/{id}/reverse",
                "/internal/v1/ledger/postings/{referenceId}",
                "/internal/v1/ledger/verification/transactions",
                "/internal/v1/ledger/verification/transactions/related",
                "/internal/v1/ledger/verification/integrity",
                "/api/v1/ledger/balances",
                "/api/v1/ledger/accounts/{id}/balance",
                "/api/v1/ledger/accounts/{id}/entries",
                "/api/v1/ledger/transactions/{id}");
        assertThat(description.<List<Object>>get(
                "$.paths['/internal/v1/ledger/transfers'].post.parameters[?(@.name == 'Idempotency-Key' "
                        + "&& @.required == true && @.schema.type == 'string')]")).hasSize(1);
        assertThat(ledger.read("/swagger-ui/index.html").status()).isEqualTo(200);
    }
}
