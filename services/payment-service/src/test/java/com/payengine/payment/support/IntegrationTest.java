package com.payengine.payment.support;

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
 * Starts the whole application with a disposable PostgreSQL container, stubs of the other
 * services and a controlled clock. Recovery runs only when a test calls the worker, and
 * events stay in the outbox unless a test provides Kafka.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"management.prometheus.metrics.export.enabled=true",
        "payengine.recovery.enabled=false", "payengine.outbox.enabled=false",
        "OPERATOR_MODE_ENABLED=true", "OPERATOR_NAME=" + PaymentTestClient.OPERATOR,
        "OPERATOR_PASSWORD=" + PaymentTestClient.OPERATOR_PASSWORD})
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, PaymentTestClient.class, Measurements.class})
@ExtendWith(InDevelopmentWorkspace.class)
public @interface IntegrationTest {
}
