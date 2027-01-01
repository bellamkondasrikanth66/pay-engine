package com.payengine.reconciliation;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.ReconciliationTestClient.Response;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@IntegrationTest
class ReconciliationServiceApplicationIT {

    @Autowired
    private ReconciliationTestClient api;

    @Test
    void listensOnThisComputerOnly(@Value("${server.address}") InetAddress address) {
        assertThat(address.isLoopbackAddress()).isTrue();
    }

    @Test
    void reportsHealthy() {
        assertThat(read("/actuator/health").<String>get("$.status")).isEqualTo("UP");
    }

    @Test
    void prometheusReadsTheMetricsOfTheProcessAndItsConnections() {
        assertThat(read("/actuator/prometheus").body()).contains("jvm_memory_used_bytes{area=\"heap\"", "process_cpu_usage",
                "hikaricp_connections_active", "hikaricp_connections_acquire_seconds_bucket", "jvm_gc_memory_allocated_bytes_total",
                "http_server_requests_seconds_bucket");
    }

    @Test
    void aRestartIsNotTheAnswerToAMissingDatabase(@Value("${management.endpoint.health.group.readiness.include}")
            String readiness) {
        assertThat(read("/actuator/health/liveness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(read("/actuator/health/readiness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(readiness).contains("db");
    }

    @Test
    void exposesOnlyHealthAndMetrics() {
        assertThat(read("/actuator").<Map<String, Object>>get("$._links"))
                .containsOnlyKeys("self", "health", "health-path", "metrics", "metrics-requiredMetricName",
                        "prometheus");
        assertThat(read("/actuator/metrics").<List<String>>get("$.names")).contains(
                "payengine.reconciliation.cases.open", "payengine.reconciliation.discrepancies.confirmed",
                "payengine.reconciliation.events.consumed", "payengine.reconciliation.events.duplicates",
                "payengine.reconciliation.events.dead.lettered");
    }

    @Test
    void metricLabelsHaveFewValues() {
        assertThat(read("/actuator/metrics/payengine.reconciliation.discrepancies.confirmed")
                .<List<String>>get("$.availableTags[*].tag")).containsExactly("type");
        assertThat(read("/actuator/metrics/payengine.reconciliation.events.dead.lettered")
                .<List<String>>get("$.availableTags[*].tag")).containsExactlyInAnyOrder("source", "reason");
    }

    @Test
    void describesEveryEndpoint() {
        Response description = read("/v3/api-docs");

        assertThat(description.<Map<String, Object>>get("$.paths")).containsOnlyKeys(
                "/api/v1/reconciliation/runs",
                "/api/v1/reconciliation/runs/{id}",
                "/api/v1/reconciliation/findings",
                "/api/v1/reconciliation/findings/{id}",
                "/api/v1/reconciliation/cases",
                "/api/v1/reconciliation/cases/{id}",
                "/api/v1/reconciliation/cases/{id}/history",
                "/api/v1/reconciliation/cases/{id}/investigation",
                "/api/v1/reconciliation/cases/{id}/notes",
                "/api/v1/reconciliation/cases/{id}/recheck",
                "/api/v1/reconciliation/cases/{id}/acknowledgement",
                "/api/v1/reconciliation/cases/{id}/test-runs",
                "/api/v1/reconciliation/cases/{id}/test-artifact",
                "/api/v1/reconciliation/summary");
        assertThat(description.<List<String>>get("$.paths['/api/v1/reconciliation/cases'].get.parameters[*].name"))
                .containsExactlyInAnyOrder("status", "severity", "type", "paymentReference", "from", "to", "page",
                        "size", "sort");
        assertThat(description.<Map<String, Object>>get(
                "$.paths['/api/v1/reconciliation/cases/{id}/acknowledgement'].post.responses"))
                .containsOnlyKeys("200", "400", "401", "403", "404", "409", "500", "503");
        assertThat(api.perform(get("/swagger-ui/index.html")).status()).isEqualTo(200);
    }

    @Test
    void returnsCorrelationId() {
        Response given = api.perform(get("/actuator/health").header("X-Correlation-Id", "test-1"));
        Response unsafe = api.perform(get("/actuator/health").header("X-Correlation-Id", "a b\nc"));

        assertThat(given.correlationId()).isEqualTo("test-1");
        assertThat(unsafe.correlationId()).matches("[0-9a-f-]{36}");
    }

    private Response read(String path) {
        return api.perform(get(path)).assertStatus(200);
    }
}
