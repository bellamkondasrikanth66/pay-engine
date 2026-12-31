package com.payengine.account;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {

    /** Uses the same image as docker-compose.yml. */
    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.7-alpine3.25");
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    WireMockServer ledgerService() {
        return new WireMockServer(options().dynamicPort());
    }

    @Bean
    DynamicPropertyRegistrar connections(WireMockServer ledgerService) {
        return registry -> registry.add("LEDGER_SERVICE_URL", ledgerService::baseUrl);
    }
}
