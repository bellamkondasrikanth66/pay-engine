package com.payengine.ledger.support;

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

    /** Uses the real provisioning script, so tests run with the same logins and privileges. */
    @Bean(initMethod = "start", destroyMethod = "stop")
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.7-alpine3.25")
                .withUsername("postgres")
                .withEnv("ACCOUNT_DB_NAME", "account_db")
                .withEnv("ACCOUNT_DB_USER", "account_service")
                .withEnv("ACCOUNT_DB_PASSWORD", "test")
                .withEnv("LEDGER_DB_NAME", "ledger_db")
                .withEnv("LEDGER_DB_OWNER_USER", "ledger_owner")
                .withEnv("LEDGER_DB_OWNER_PASSWORD", "test")
                .withEnv("LEDGER_DB_USER", "ledger_service")
                .withEnv("LEDGER_DB_PASSWORD", "test")
                .withEnv("PAYMENT_DB_NAME", "payment_db")
                .withEnv("PAYMENT_DB_OWNER_USER", "payment_owner")
                .withEnv("PAYMENT_DB_OWNER_PASSWORD", "test")
                .withEnv("PAYMENT_DB_USER", "payment_service")
                .withEnv("PAYMENT_DB_PASSWORD", "test")
                .withEnv("NOTIFICATION_DB_NAME", "notification_db")
                .withEnv("NOTIFICATION_DB_OWNER_USER", "notification_owner")
                .withEnv("NOTIFICATION_DB_OWNER_PASSWORD", "test")
                .withEnv("NOTIFICATION_DB_USER", "notification_service")
                .withEnv("NOTIFICATION_DB_PASSWORD", "test")
                .withEnv("FRAUD_DB_NAME", "fraud_db")
                .withEnv("FRAUD_DB_OWNER_USER", "fraud_owner")
                .withEnv("FRAUD_DB_OWNER_PASSWORD", "test")
                .withEnv("FRAUD_DB_USER", "fraud_service")
                .withEnv("FRAUD_DB_PASSWORD", "test")
                .withEnv("RECONCILIATION_DB_NAME", "reconciliation_db")
                .withEnv("RECONCILIATION_DB_OWNER_USER", "reconciliation_owner")
                .withEnv("RECONCILIATION_DB_OWNER_PASSWORD", "test")
                .withEnv("RECONCILIATION_DB_USER", "reconciliation_service")
                .withEnv("RECONCILIATION_DB_PASSWORD", "test")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(
                                Path.of("../../infrastructure/postgres/init/01-create-service-databases.sh"), 0755),
                        "/docker-entrypoint-initdb.d/01-create-service-databases.sh");
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    WireMockServer accountService() {
        return new WireMockServer(options().dynamicPort());
    }

    @Bean
    DynamicPropertyRegistrar connections(PostgreSQLContainer postgres, WireMockServer accountService) {
        return registry -> {
            registry.add("LEDGER_DB_HOST", postgres::getHost);
            registry.add("POSTGRES_PORT", () -> postgres.getMappedPort(5432));
            registry.add("LEDGER_DB_PASSWORD", () -> "test");
            registry.add("LEDGER_DB_OWNER_PASSWORD", () -> "test");
            registry.add("ACCOUNT_SERVICE_URL", accountService::baseUrl);
            // Generous, because the concurrency tests make many calls at once.
            registry.add("spring.http.clients.read-timeout", () -> "10s");
        };
    }

    @Bean
    AccountServiceStub accountServiceStub(WireMockServer accountService) {
        return new AccountServiceStub(accountService);
    }

    @Bean
    LedgerDatabase ledgerDatabase(PostgreSQLContainer postgres) {
        return new LedgerDatabase(postgres.getHost(), postgres.getMappedPort(5432));
    }
}
