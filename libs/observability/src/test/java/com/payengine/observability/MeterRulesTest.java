package com.payengine.observability;

import java.time.Duration;

import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = TestApplication.class, properties = "management.defaults.metrics.export.enabled=true")
class MeterRulesTest {

    @Autowired
    private PrometheusMeterRegistry registry;

    @Test
    void durationsHaveFixedBuckets() {
        Timer.builder("http.server.requests").register(registry).record(Duration.ofMillis(30));
        Timer.builder("payengine.ledger.postings").register(registry).record(Duration.ofMillis(30));
        Timer.builder("payengine.reconciliation.runs").register(registry).record(Duration.ofMinutes(3));
        Timer.builder("lettuce").tag("db.operation", "INFO").tag("net.sock.peer.addr", "10.1.2.3").register(registry).record(Duration.ofMillis(2));
        Timer.builder("something.else").register(registry).record(Duration.ofMillis(2));

        String metrics = registry.scrape();
        assertThat(metrics).contains(
                "http_server_requests_seconds_bucket{le=\"0.025\"} 0", "http_server_requests_seconds_bucket{le=\"0.05\"} 1",
                "payengine_ledger_postings_seconds_bucket{le=\"0.05\"} 1",
                "payengine_reconciliation_runs_seconds_bucket{le=\"300.0\"} 1",
                "lettuce_seconds_bucket{db_operation=\"INFO\",le=\"0.005\"} 1");
        assertThat(metrics).doesNotContain("something_else_seconds_bucket", "10.1.2.3");
        assertThat(metrics.lines().filter(line -> line.startsWith("http_server_requests_seconds_bucket"))).hasSize(12);
    }

    @Test
    void mostMeasurementsOfTheKafkaClientsAreRefused() {
        registry.gauge("kafka.consumer.fetch.manager.records.lag", 3);
        registry.gauge("kafka.consumer.fetch.manager.fetch.latency.avg", 3);
        registry.gauge("kafka.producer.node.request.rate", 3);

        assertThat(registry.scrape()).contains("kafka_consumer_fetch_manager_records_lag")
                .doesNotContain("latency_avg", "kafka_producer");
    }

    @Test
    void theProcessIsMeasured() {
        assertThat(registry.scrape()).contains("jvm_memory_used_bytes", "jvm_gc_", "jvm_threads_live_threads",
                "process_cpu_usage", "process_uptime_seconds", "jvm_classes_loaded_classes",
                "disk_free_bytes", "disk_total_bytes")
                .doesNotContain("jvm_threads_states_threads", "jvm_buffer");
    }
}
