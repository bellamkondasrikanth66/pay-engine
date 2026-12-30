package com.payengine.payment.support;

import java.nio.file.Path;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {

    /** Uses the real provisioning script, so tests run with the same logins and privileges. */
    @Bean(initMethod = "start", destroyMethod = "stop")
    PostgreSQLContainer postgres() {
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine3.25").withUsername("postgres");
        postgres.withEnv("ACCOUNT_DB_NAME", "account_db")
                .withEnv("ACCOUNT_DB_USER", "account_service")
                .withEnv("ACCOUNT_DB_PASSWORD", "test");
        for (String service : new String[] {"ledger", "payment", "notification", "fraud",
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
    WireMockServer accountService() {
        return new WireMockServer(options().dynamicPort());
    }

    @Bean(destroyMethod = "close")
    LedgerStub ledgerService() {
        return new LedgerStub();
    }

    @Bean(destroyMethod = "close")
    FraudServiceStub fraudService() {
        return new FraudServiceStub();
    }

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    DynamicPropertyRegistrar connections(PostgreSQLContainer postgres, WireMockServer accountService,
            LedgerStub ledgerService, FraudServiceStub fraudService) {
        return registry -> {
            registry.add("PAYMENT_DB_HOST", postgres::getHost);
            registry.add("POSTGRES_PORT", () -> postgres.getMappedPort(5432));
            registry.add("PAYMENT_DB_PASSWORD", () -> "test");
            registry.add("PAYMENT_DB_OWNER_PASSWORD", () -> "test");
            registry.add("ACCOUNT_SERVICE_URL", accountService::baseUrl);
            registry.add("LEDGER_SERVICE_URL", ledgerService::url);
            registry.add("FRAUD_SERVICE_URL", fraudService::url);
            // Generous, so that a busy machine does not look like an unavailable service.
            registry.add("payengine.account-service.response-timeout", () -> "20s");
            registry.add("payengine.fraud-service.response-timeout", () -> "20s");
            registry.add("payengine.ledger-service.response-timeout", () -> "20s");
        };
    }

    @Bean
    AccountServiceStub accountServiceStub(WireMockServer accountService) {
        return new AccountServiceStub(accountService);
    }

    @Bean
    PaymentDatabase paymentDatabase(PostgreSQLContainer postgres) {
        return new PaymentDatabase(postgres.getHost(), postgres.getMappedPort(5432));
    }
}
