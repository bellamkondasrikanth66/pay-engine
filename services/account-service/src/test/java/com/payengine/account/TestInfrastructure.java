package com.payengine.account;

import java.nio.file.Path;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {

    /**
     * Uses the real provisioning script, so tests run with the same login. A superuser would not be
     * subject to row-level security.
     */
    @Bean(initMethod = "start", destroyMethod = "stop")
    PostgreSQLContainer postgres() {
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine3.25").withUsername("postgres");
        for (String service : new String[] {"account", "ledger", "payment", "notification", "fraud",
                "reconciliation"}) {
            String prefix = service.toUpperCase() + "_DB_";
            postgres.withEnv(prefix + "NAME", service + "_db")
                    .withEnv(prefix + "OWNER_USER", service + "_owner")
                    .withEnv(prefix + "OWNER_PASSWORD", "test")
                    .withEnv(prefix + "USER", service + "_service")
                    .withEnv(prefix + "PASSWORD", "test");
        }
        return postgres.withCopyFileToContainer(
                MountableFile.forHostPath(
                        Path.of("../../infrastructure/postgres/init/01-create-service-databases.sh"), 0755),
                "/docker-entrypoint-initdb.d/01-create-service-databases.sh");
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    WireMockServer ledgerService() {
        return new WireMockServer(options().dynamicPort());
    }

    @Bean
    DynamicPropertyRegistrar connections(PostgreSQLContainer postgres, WireMockServer ledgerService) {
        return registry -> {
            registry.add("ACCOUNT_DB_HOST", postgres::getHost);
            registry.add("POSTGRES_PORT", () -> postgres.getMappedPort(5432));
            registry.add("ACCOUNT_DB_PASSWORD", () -> "test");
            registry.add("LEDGER_SERVICE_URL", ledgerService::baseUrl);
        };
    }
}
