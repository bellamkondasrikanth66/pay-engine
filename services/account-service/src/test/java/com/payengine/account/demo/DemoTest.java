package com.payengine.account.demo;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.payengine.account.IntegrationTest;

import org.springframework.test.context.TestPropertySource;

/** All other services are simulated by the server that otherwise only simulates the ledger service. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@IntegrationTest
@TestPropertySource(properties = {
        "PAYMENT_SERVICE_URL=${LEDGER_SERVICE_URL}",
        "FRAUD_SERVICE_URL=${LEDGER_SERVICE_URL}",
        "NOTIFICATION_SERVICE_URL=${LEDGER_SERVICE_URL}",
        "RECONCILIATION_SERVICE_URL=${LEDGER_SERVICE_URL}",
        "payengine.demo.max-stored=16"})
@interface DemoTest {
}
