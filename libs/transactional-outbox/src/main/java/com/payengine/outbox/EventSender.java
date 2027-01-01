package com.payengine.outbox;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import com.payengine.observability.EventTraces;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.StringSerializer;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.MicrometerProducerListener;
import org.springframework.kafka.support.ProducerListener;

/** Sends one event and returns only after Kafka has acknowledged it. */
class EventSender implements DisposableBean {

    private static final Duration LONGEST_METADATA_WAIT = Duration.ofSeconds(5);

    private static final Duration LONGEST_DELIVERY = Duration.ofSeconds(10);

    static final Duration LONGEST_SEND = LONGEST_METADATA_WAIT.plus(LONGEST_DELIVERY);

    /** Problems with the event itself, which waiting alone does not solve. */
    private static final List<Class<? extends Exception>> REFUSALS = List.of(RecordTooLargeException.class,
            SerializationException.class, InvalidTopicException.class, AuthorizationException.class);

    private final DefaultKafkaProducerFactory<String, String> producers;

    private final KafkaTemplate<String, String> kafka;

    private final JsonMapper json;

    private final String source;

    EventSender(Map<String, Object> connection, JsonMapper json, String source, MeterRegistry registry) {
        // Set here and not in each service's configuration, so that no service can publish
        // financial events with weaker guarantees.
        connection.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        connection.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        connection.put(ProducerConfig.ACKS_CONFIG, "all");
        connection.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        connection.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, LONGEST_METADATA_WAIT.toMillis());
        connection.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000);
        connection.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, (int) LONGEST_DELIVERY.toMillis());
        connection.put(ProducerConfig.LINGER_MS_CONFIG, 0);
        this.producers = new DefaultKafkaProducerFactory<>(connection);
        producers.addListener(new MicrometerProducerListener<>(registry));
        this.kafka = new KafkaTemplate<>(producers);
        // The default listener would write the content of failed events to the log. The
        // publisher reports failures itself.
        kafka.setProducerListener(new ProducerListener<>() {
        });
        this.json = json;
        this.source = source;
    }

    /** @param cause the span that the consumers can link to, or null */
    void send(OutboxEvent event, String cause) throws NotAcknowledgedException {
        try {
            String envelope = json.writeValueAsString(
                    EventEnvelope.of(event, source, json.readTree(event.payload())));
            ProducerRecord<String, String> message =
                    new ProducerRecord<>(event.topic(), event.partitionKey(), envelope);
            EventTraces.write(message, cause);
            // Ends in time by itself, because the producer gives up after its delivery timeout.
            kafka.send(message).get();
        }
        catch (ExecutionException ex) {
            throw new NotAcknowledgedException(ex.getCause());
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new NotAcknowledgedException(ex);
        }
        catch (RuntimeException ex) {
            throw new NotAcknowledgedException(ex);
        }
    }

    @Override
    public void destroy() {
        producers.destroy();
    }

    /** Kafka did not confirm the event. It may still have been stored. */
    static class NotAcknowledgedException extends Exception {

        private final transient Throwable reason;

        NotAcknowledgedException(Throwable cause) {
            super(cause);
            Throwable root = cause;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            this.reason = root;
        }

        boolean isRefusal() {
            return REFUSALS.stream().anyMatch(type -> type.isInstance(reason));
        }

        String describe() {
            String description = reason.getClass().getSimpleName() + ": " + reason.getMessage();
            return description.length() <= 500 ? description : description.substring(0, 500);
        }
    }
}
