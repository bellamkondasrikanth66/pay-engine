package com.payengine.account.simulation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.payengine.account.IntegrationTest;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.TestPropertySource;

/** With a stand-in for the other services. Runs are executed when a test asks for it. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@IntegrationTest
@Import({SimulationTest.Services.class, SimulationTestClient.class})
@TestPropertySource(properties = {"payengine.simulations.patience=0s", "payengine.demo.response-timeout=2s"})
@interface SimulationTest {

    @TestConfiguration(proxyBeanMethods = false)
    class Services {

        @Bean(destroyMethod = "close")
        FakeServices fakeServices() {
            return new FakeServices();
        }

        @Bean
        DynamicPropertyRegistrar fakeServiceUrls(FakeServices services) {
            return registry -> {
                for (String name : new String[] {"payment", "ledger", "fraud", "notification", "reconciliation"}) {
                    registry.add("payengine.demo.services." + name, services::url);
                }
            };
        }
    }
}
