package com.payengine.payment.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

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
@SpringBootTest(properties = {"payengine.recovery.enabled=false", "payengine.outbox.enabled=false"})
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, PaymentTestClient.class})
public @interface IntegrationTest {
}
