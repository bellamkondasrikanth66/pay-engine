package com.payengine.outbox;

import java.time.Clock;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaConfigBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Adds an outbox to a service that has the {@code outbox_events} table. The service creates
 * that table in its own database, with its own migration.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
        "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration"})
@EnableConfigurationProperties({OutboxProperties.class, KafkaProperties.class})
public class OutboxAutoConfiguration {

    /** Independent of the service's own JSON settings, which exist for its REST API. */
    private final JsonMapper json = JsonMapper.builder()
            .changeDefaultPropertyInclusion(value -> value.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    @Bean
    Outbox outbox(JdbcClient jdbc, ObjectProvider<Clock> clock) {
        return new Outbox(jdbc, json, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    OutboxStore outboxStore(JdbcClient jdbc, ObjectProvider<Clock> clock, OutboxProperties properties) {
        return new OutboxStore(jdbc, clock.getIfAvailable(Clock::systemUTC), properties.leaseDuration());
    }

    @Bean
    EventSender outboxEventSender(KafkaProperties kafka, KafkaConnectionDetails connection,
            @Value("${spring.application.name}") String source) {
        return new EventSender(KafkaConfigBuilder.of(kafka).producer().withConnectionDetails(connection).build(),
                json, source);
    }

    @Bean
    OutboxPublisher outboxPublisher(OutboxStore store, EventSender sender, OutboxProperties properties,
            MeterRegistry registry) {
        return new OutboxPublisher(store, sender, properties, new OutboxMetrics(registry, store));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "payengine.outbox.enabled", matchIfMissing = true)
    static class Scheduling {

        @Bean
        OutboxScheduler outboxScheduler(OutboxPublisher publisher) {
            return new OutboxScheduler(publisher);
        }
    }
}
