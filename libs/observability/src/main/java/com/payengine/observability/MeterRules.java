package com.payengine.observability;

import java.util.Set;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.config.MeterFilterReply;

/**
 * Refuses measurements that nobody looks at. The Kafka clients alone offer hundreds, most of them for
 * each topic, partition and node.
 */
class MeterRules implements MeterFilter {

    private static final Set<String> KAFKA = Set.of(
            "kafka.consumer.fetch.manager.records.lag",
            "kafka.consumer.fetch.manager.records.consumed.total",
            "kafka.consumer.coordinator.last.heartbeat.seconds.ago",
            "kafka.consumer.coordinator.rebalance.total",
            "kafka.consumer.coordinator.assigned.partitions",
            "kafka.consumer.connection.count",
            "kafka.producer.connection.count",
            "kafka.producer.request.latency.avg",
            "kafka.producer.record.send.total",
            "kafka.producer.record.retry.total",
            "kafka.producer.record.error.total");

    /** Measured elsewhere in a more useful way, or not used at all. */
    private static final Set<String> UNUSED = Set.of("spring.data.repository.invocations",
            "tomcat.sessions", "jvm.threads.states", "executor",
            "application", "disk", "jdbc.connections", "http.client.requests.active", "jvm.info", "jvm.compilation",
            "jvm.buffer");

    /** Addresses, which say nothing about the work and would be different after every move. */
    private static final Set<String> ADDRESSES = Set.of("net.sock.peer.addr", "net.sock.peer.port", "net.transport",
            "db.system", "routeUri", "spring.cloud.gateway.route.uri", "client.name");

    @Override
    public Meter.Id map(Meter.Id id) {
        return id.getTags().stream().noneMatch(tag -> ADDRESSES.contains(tag.getKey())) ? id
                : id.replaceTags(id.getTags().stream().filter(tag -> !ADDRESSES.contains(tag.getKey())).toList());
    }

    @Override
    public MeterFilterReply accept(Meter.Id id) {
        String name = id.getName();
        if (name.startsWith("kafka.") || name.startsWith("spring.kafka.")) {
            return name.startsWith("spring.kafka.listener") || KAFKA.contains(name) ? MeterFilterReply.NEUTRAL
                    : MeterFilterReply.DENY;
        }
        return UNUSED.stream().anyMatch(unused -> name.equals(unused) || name.startsWith(unused + "."))
                ? MeterFilterReply.DENY : MeterFilterReply.NEUTRAL;
    }
}
