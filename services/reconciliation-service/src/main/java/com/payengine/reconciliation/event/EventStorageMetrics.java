package com.payengine.reconciliation.event;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.Tags;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.LogDirDescription;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.Node;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/**
 * How much of the disk Kafka uses for all topics together. Only this service asks, because the answer is the same for
 * everybody, and it reads events of every kind anyway.
 */
@Component
class EventStorageMetrics implements DisposableBean {

    private static final int TIMEOUT_MS = 5000;

    private final Map<String, Object> settings;

    private Admin kafka;

    EventStorageMetrics(SampledGauges gauges, KafkaAdmin admin) {
        this.settings = new HashMap<>(admin.getConfigurationProperties());
        settings.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, TIMEOUT_MS);
        settings.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, TIMEOUT_MS);
        gauges.from(this::storedBytes).gauge("payengine.events.storage", "Size of all topics on the disk of Kafka",
                "bytes", Tags.empty(), bytes -> bytes);
    }

    private synchronized Long storedBytes() {
        if (kafka == null) {
            kafka = Admin.create(settings);
        }
        try {
            var brokers = kafka.describeCluster().nodes().get(TIMEOUT_MS, TimeUnit.MILLISECONDS).stream()
                    .map(Node::id).toList();
            return kafka.describeLogDirs(brokers).allDescriptions().get(TIMEOUT_MS, TimeUnit.MILLISECONDS).values()
                    .stream().flatMap(folders -> folders.values().stream())
                    .map(LogDirDescription::replicaInfos).flatMap(replicas -> replicas.values().stream())
                    .mapToLong(replica -> replica.size()).sum();
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new KafkaException("Interrupted", ex);
        }
        catch (ExecutionException | TimeoutException ex) {
            throw new KafkaException("Kafka did not tell the size of its topics", ex);
        }
    }

    @Override
    public synchronized void destroy() {
        if (kafka != null) {
            kafka.close(Duration.ofSeconds(2));
        }
    }
}
