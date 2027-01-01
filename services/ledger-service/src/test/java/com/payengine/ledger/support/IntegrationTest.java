package com.payengine.ledger.support;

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
 * Starts the whole application with a disposable PostgreSQL container and a stubbed account
 * service. Events stay in the outbox unless a test provides Kafka.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"payengine.outbox.enabled=false", "management.prometheus.metrics.export.enabled=true"})
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, LedgerTestClient.class, Measurements.class})
@ExtendWith(InDevelopmentWorkspace.class)
public @interface IntegrationTest {
}
