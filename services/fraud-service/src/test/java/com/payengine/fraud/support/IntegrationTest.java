package com.payengine.fraud.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.payengine.observability.Measurements;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Starts the whole application, including its Kafka consumer, with disposable PostgreSQL and
 * Kafka containers. Retries are the real ones, only with short delays. The profile makes it
 * possible to change rules, which tests must undo with {@link FraudTestClient#restoreRules()}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"management.prometheus.metrics.export.enabled=true",
        "payengine.consumer.initial-delay=50ms", "payengine.consumer.max-delay=200ms",
        "spring.datasource.hikari.connection-timeout=1000"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, FraudTestClient.class, PaymentEventStream.class, Measurements.class})
@ExtendWith(InDevelopmentWorkspace.class)
public @interface IntegrationTest {
}
