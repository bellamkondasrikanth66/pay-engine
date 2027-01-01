package com.payengine.account;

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
 * Starts the whole application against a disposable PostgreSQL container and a simulated ledger
 * service. Wallets are only requested, and demo workspaces only prepared, when a test asks for it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"management.prometheus.metrics.export.enabled=true",
        "payengine.wallet-provisioning.enabled=false", "payengine.demo.enabled=false"})
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, Measurements.class})
@ExtendWith(InDevelopmentWorkspace.class)
public @interface IntegrationTest {
}
