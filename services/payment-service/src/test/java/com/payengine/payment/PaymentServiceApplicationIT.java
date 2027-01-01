package com.payengine.payment;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class PaymentServiceApplicationIT {

    @Autowired
    private PaymentTestClient payments;

    @Test
    void listensOnThisComputerOnly(@Value("${server.address}") InetAddress address) {
        assertThat(address.isLoopbackAddress()).isTrue();
    }

    @Test
    void reportsHealthy() {
        payments.read("/actuator/health").assertStatus(200, "UP");
    }

    @Test
    void prometheusReadsTheMetricsOfTheProcessAndItsConnections() {
        assertThat(payments.read("/actuator/prometheus").body()).contains("jvm_memory_used_bytes{area=\"heap\"", "process_cpu_usage",
                "hikaricp_connections_active", "hikaricp_connections_acquire_seconds_bucket", "jvm_gc_memory_allocated_bytes_total",
                "http_server_requests_seconds_bucket");
    }

    @Test
    void aRestartIsNotTheAnswerToAMissingDatabase(@Value("${management.endpoint.health.group.readiness.include}")
            String readiness) {
        assertThat(payments.read("/actuator/health/liveness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(payments.read("/actuator/health/readiness").body()).contains("UP").doesNotContain("database", "PostgreSQL");
        assertThat(readiness).contains("db");
    }

    @Test
    void describesEveryEndpoint() {
        Response description = payments.read("/v3/api-docs");

        assertThat(description.<Map<String, Object>>get("$.paths")).containsOnlyKeys(
                "/api/v1/payments",
                "/api/v1/payments/summary",
                "/api/v1/payments/timeline",
                "/api/v1/payments/{id}",
                "/api/v1/payments/{id}/history",
                "/api/v1/payments/{id}/refund",
                "/api/v1/payments/{id}/refunds",
                "/api/v1/refunds/{id}",
                "/internal/v1/reviews",
                "/internal/v1/reviews/{paymentId}",
                "/internal/v1/reviews/{paymentId}/approve",
                "/internal/v1/reviews/{paymentId}/reject",
                "/internal/v1/reviews/{paymentId}/retry-assessment",
                "/internal/v1/reviews/{paymentId}/recheck-ledger",
                "/internal/v1/reviews/refunds/{refundId}/recheck-ledger",
                "/internal/v1/payments/verification",
                "/internal/v1/payments/verification/claims",
                "/internal/v1/payments/verification/{paymentId}",
                "/internal/v1/payments/verification/{paymentId}/events");
        assertThat(description.body()).doesNotContain("X-Controlled-Failure", "demo-allowance");
        assertThat(description.<List<Object>>get("$.paths['/api/v1/payments'].post.parameters[?(@.name == "
                + "'Idempotency-Key' && @.required == true && @.schema.type == 'string')]")).hasSize(1);
        assertThat(description.<List<String>>get("$.paths['/api/v1/payments'].get.parameters[*].name"))
                .containsExactlyInAnyOrder("status", "accountId", "reference", "from", "to", "minAmount",
                        "maxAmount", "page", "size", "sort");
        assertThat(payments.read("/swagger-ui/index.html").status()).isEqualTo(200);
    }

    @Test
    void reportsUnknownPathsInTheSameFormat() {
        payments.read("/api/v1/nothing").assertProblem(404, "NOT_FOUND");
    }
}
