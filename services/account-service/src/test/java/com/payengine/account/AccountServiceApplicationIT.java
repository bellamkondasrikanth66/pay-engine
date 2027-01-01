package com.payengine.account;

import java.net.InetAddress;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class AccountServiceApplicationIT {

    @Autowired
    private MockMvc mvc;

    @Test
    void contextLoads() {
    }

    @Test
    void listensOnThisComputerOnly(@Value("${server.address}") InetAddress address) {
        assertThat(address.isLoopbackAddress()).isTrue();
    }

    @Test
    void reportsHealthy() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void prometheusReadsTheMetricsOfTheProcessAndItsConnections() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk()).andExpect(content().string(allOf(
                containsString("jvm_memory_used_bytes{area=\"heap\""), containsString("process_cpu_usage"),
                containsString("hikaricp_connections_active"),
                containsString("hikaricp_connections_acquire_seconds_bucket"))));
    }

    @Test
    void aRestartIsNotTheAnswerToAMissingDatabase(@Value("${management.endpoint.health.group.readiness.include}")
            String readiness) throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(jsonPath("$.status").value("UP"));
        assertThat(readiness).contains("db");
    }

    @Test
    void returnsCorrelationId() throws Exception {
        mvc.perform(get("/api/v1/unknown").header("X-Correlation-Id", "test-1"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-Correlation-Id", "test-1"));
    }
}
