package com.payengine.reconciliation.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.payengine.observability.Measurements;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Starts the whole application, including its Kafka consumer, with disposable PostgreSQL and
 * Kafka containers. Retries are the real ones, only with short delays. The workers do not run
 * by themselves, so that each test decides when something is verified.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"management.prometheus.metrics.export.enabled=true",
        "payengine.consumer.initial-delay=50ms", "payengine.consumer.max-delay=200ms",
        "spring.datasource.hikari.connection-timeout=1000", "payengine.verification.enabled=false",
        "payengine.runs.enabled=false", "payengine.runs.page-size=3", "OPERATOR_MODE_ENABLED=true",
        "OPERATOR_NAME=" + ReconciliationTestClient.OPERATOR,
        "OPERATOR_PASSWORD=" + ReconciliationTestClient.OPERATOR_PASSWORD})
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, EventStream.class, ReconciliationTestClient.class, Measurements.class})
@ExtendWith(InDevelopmentWorkspace.class)
public @interface IntegrationTest {
}
