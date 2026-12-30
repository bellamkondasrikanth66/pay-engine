package com.payengine.reconciliation.support;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.jspecify.annotations.Nullable;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.listener.RetryListener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Publishes to the topics the service listens to, and observes from outside what became of it. */
@TestComponent
public class EventStream implements DisposableBean {

    public static final String PAYMENTS = "payengine.payment.events.v1";

    public static final String LEDGER = "payengine.ledger.events.v1";

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    private final KafkaTemplate<byte[], byte[]> kafka;

    private final KafkaListenerEndpointRegistry listeners;

    private final Map<String, String> groups;

    private final String servers;

    private final Admin admin;

    private final Map<String, Integer> failedDeliveries = new ConcurrentHashMap<>();

    private final Map<String, Integer> refusedDeadLetters = new ConcurrentHashMap<>();

    EventStream(KafkaTemplate<byte[], byte[]> kafka, KafkaListenerEndpointRegistry listeners,
            DefaultErrorHandler errorHandler, @Value("${spring.kafka.bootstrap-servers}") String servers,
            @Value("${payengine.consumer.payment-group}") String paymentGroup,
            @Value("${payengine.consumer.ledger-group}") String ledgerGroup) {
        this.kafka = kafka;
        this.listeners = listeners;
        this.groups = Map.of(PAYMENTS, paymentGroup, LEDGER, ledgerGroup);
        this.servers = servers;
        this.admin = Admin.create(Map.of("bootstrap.servers", servers));
        errorHandler.setRetryListeners(new RetryListener() {

            @Override
            public void failedDelivery(ConsumerRecord<?, ?> record, @Nullable Exception ex, int attempt) {
                failedDeliveries.merge(position(record.topic(), record.partition(), record.offset()), 1, Integer::sum);
            }

            @Override
            public void recoveryFailed(ConsumerRecord<?, ?> record, @Nullable Exception original, Exception failure) {
                refusedDeadLetters.merge(position(record.topic(), record.partition(), record.offset()), 1,
                        Integer::sum);
            }
        });
    }

    public RecordMetadata publish(TestEvent event) {
        return publish(event.topic(), event.aggregateId().toString(), event.bytes());
    }

    public RecordMetadata publish(String topic, String key, byte[] value) {
        return get(kafka.send(topic, key.getBytes(StandardCharsets.UTF_8), value)).getRecordMetadata();
    }

    /** Publishes and waits until the consumer has committed the offset, which is its last step. */
    public RecordMetadata publishAndAwait(TestEvent event) {
        RecordMetadata record = publish(event);
        awaitHandled(record);
        return record;
    }

    public void awaitHandled(RecordMetadata record) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(50)).until(() -> isHandled(record));
    }

    public boolean isHandled(RecordMetadata record) {
        OffsetAndMetadata committed = get(admin.listConsumerGroupOffsets(groups.get(record.topic()))
                .partitionsToOffsetAndMetadata()).get(new TopicPartition(record.topic(), record.partition()));
        return committed != null && committed.offset() > record.offset();
    }

    public void awaitFailedDeliveries(RecordMetadata record, int count) {
        awaitCount(failedDeliveries, record, count);
    }

    public int failedDeliveries(RecordMetadata record) {
        return failedDeliveries.getOrDefault(position(record.topic(), record.partition(), record.offset()), 0);
    }

    public void awaitRefusedDeadLetters(RecordMetadata record, int count) {
        awaitCount(refusedDeadLetters, record, count);
    }

    /** What happens if the service stops after its database commit and before Kafka knows about it. */
    public void restartConsumerFrom(RecordMetadata record) {
        stopConsumer(record.topic());
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        // Kafka refuses this until the consumer has left the group.
        await().atMost(PATIENCE).ignoreExceptions().untilAsserted(() -> get(admin.alterConsumerGroupOffsets(
                groups.get(record.topic()),
                Map.of(partition, new OffsetAndMetadata(record.offset()))).all()));
        startConsumer(record.topic());
    }

    public void stopConsumer(String topic) {
        consumer(topic).stop();
        assertThat(consumer(topic).isRunning()).isFalse();
    }

    public void startConsumer(String topic) {
        consumer(topic).start();
    }

    private MessageListenerContainer consumer(String topic) {
        return listeners.getListenerContainer(topic.equals(PAYMENTS) ? "payment-events" : "ledger-events");
    }

    public static String deadLetterTopic(String topic) {
        return topic + ".reconciliation.dlt";
    }

    /** Every dead-lettered copy of one record. */
    public List<ConsumerRecord<byte[], byte[]>> deadLettersOf(RecordMetadata original) {
        List<ConsumerRecord<byte[], byte[]>> found = new ArrayList<>();
        try (KafkaConsumer<byte[], byte[]> reader = new KafkaConsumer<>(Map.of("bootstrap.servers", servers),
                new ByteArrayDeserializer(), new ByteArrayDeserializer())) {
            TopicPartition partition = new TopicPartition(deadLetterTopic(original.topic()), 0);
            reader.assign(List.of(partition));
            reader.seekToBeginning(List.of(partition));
            long end = reader.endOffsets(List.of(partition)).get(partition);
            while (reader.position(partition) < end) {
                reader.poll(Duration.ofMillis(200)).forEach(found::add);
            }
        }
        return found.stream()
                .filter(record -> Integer.toString(original.partition())
                        .equals(headers(record).get("original-partition"))
                        && Long.toString(original.offset()).equals(headers(record).get("original-offset")))
                .toList();
    }

    public static Map<String, String> headers(ConsumerRecord<?, ?> record) {
        Map<String, String> headers = new HashMap<>();
        record.headers().forEach(
                header -> headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8)));
        return headers;
    }

    /** Returns only after the broker really refuses records. */
    public void refuseDeadLetters(String topic) {
        limitDeadLetterSize(topic, "1");
        await().atMost(PATIENCE).until(() -> {
            try {
                kafka.send(deadLetterTopic(topic), new byte[] {1}).get(10, TimeUnit.SECONDS);
                return false;
            }
            catch (ExecutionException ex) {
                return true;
            }
        });
    }

    public void acceptDeadLetters(String topic) {
        limitDeadLetterSize(topic, "1048588");
    }

    private void limitDeadLetterSize(String topic, String bytes) {
        Collection<AlterConfigOp> change = List.of(new AlterConfigOp(
                new ConfigEntry("max.message.bytes", bytes), AlterConfigOp.OpType.SET));
        get(admin.incrementalAlterConfigs(
                Map.of(new ConfigResource(ConfigResource.Type.TOPIC, deadLetterTopic(topic)), change)).all());
    }

    private static void awaitCount(Map<String, Integer> counts, RecordMetadata record, int count) {
        await().atMost(PATIENCE).until(
                () -> counts.getOrDefault(position(record.topic(), record.partition(), record.offset()), 0) >= count);
    }

    private static String position(String topic, int partition, long offset) {
        return topic + "-" + partition + "@" + offset;
    }

    private static <T> T get(KafkaFuture<T> future) {
        return get(future.toCompletionStage().toCompletableFuture());
    }

    private static <T> T get(CompletableFuture<T> future) {
        try {
            return future.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Override
    public void destroy() {
        admin.close();
    }
}
