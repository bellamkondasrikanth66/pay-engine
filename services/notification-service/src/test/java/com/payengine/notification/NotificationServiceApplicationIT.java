package com.payengine.notification;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import com.payengine.notification.support.IntegrationTest;
import com.payengine.notification.support.NotificationTestClient;
import com.payengine.notification.support.NotificationTestClient.Response;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@IntegrationTest
class NotificationServiceApplicationIT {

    @Autowired
    private NotificationTestClient api;

    @Test
    void listensOnThisComputerOnly(@Value("${server.address}") InetAddress address) {
        assertThat(address.isLoopbackAddress()).isTrue();
    }

    @Test
    void reportsHealthy() {
        assertThat(api.read("/actuator/health").assertOk().<String>get("$.status")).isEqualTo("UP");
    }

    @Test
    void prometheusReadsTheMetricsOfTheProcessAndItsConnections() {
        assertThat(api.read("/actuator/prometheus").body()).contains("jvm_memory_used_bytes{area=\"heap\"", "process_cpu_usage",
                "hikaricp_connections_active", "hikaricp_connections_acquire_seconds_bucket", "jvm_gc_memory_allocated_bytes_total",
                "http_server_requests_seconds_bucket");
    }

    @Test
    void aRestartIsNotTheAnswerToAMissingDatabase(@Value("${management.endpoint.health.group.readiness.include}")
            String readiness) {
        assertThat(api.read("/actuator/health/liveness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(api.read("/actuator/health/readiness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(readiness).contains("db");
    }

    @Test
    void exposesOnlyHealthAndMetrics() {
        assertThat(api.read("/actuator").assertOk().<Map<String, Object>>get("$._links"))
                .containsOnlyKeys("self", "health", "health-path", "metrics", "metrics-requiredMetricName",
                        "prometheus");
        assertThat(api.read("/actuator/metrics").<List<String>>get("$.names")).contains(
                "payengine.notifications.events.consumed", "payengine.notifications.events.duplicates",
                "payengine.notifications.created", "payengine.notifications.events.dead.lettered");
    }

    @Test
    void describesEveryEndpoint() {
        Response description = api.read("/v3/api-docs").assertOk();

        assertThat(description.<Map<String, Object>>get("$.paths")).containsOnlyKeys(
                "/api/v1/notifications",
                "/api/v1/notifications/summary",
                "/api/v1/notifications/accounts/{accountId}",
                "/api/v1/notifications/{id}",
                "/api/v1/notifications/{id}/read");
        assertThat(description.<List<String>>get("$.paths['/api/v1/notifications'].get.parameters[*].name"))
                .containsExactlyInAnyOrder("accountId", "read", "type", "from", "to", "page", "size", "sort");
        assertThat(api.read("/swagger-ui/index.html").status()).isEqualTo(200);
    }

    @Test
    void returnsCorrelationId() {
        Response given = api.perform(get("/actuator/health").header("X-Correlation-Id", "test-1"));
        Response unsafe = api.perform(get("/actuator/health").header("X-Correlation-Id", "a b\nc"));

        assertThat(given.correlationId()).isEqualTo("test-1");
        assertThat(unsafe.correlationId()).matches("[0-9a-f-]{36}");
    }
}
