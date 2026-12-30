package com.payengine.reconciliation.support;

import java.nio.file.Path;

import org.apache.kafka.clients.admin.NewTopic;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.context.DynamicPropertyRegistrar;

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
    KafkaContainer kafka() {
        return new KafkaContainer("apache/kafka:4.4.0")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m")
                .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    }

    // Spring creates these topics before it starts the consumers.
    @Bean
    KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(
                new NewTopic(EventStream.PAYMENTS, 3, (short) 1),
                new NewTopic(EventStream.LEDGER, 3, (short) 1),
                new NewTopic(EventStream.deadLetterTopic(EventStream.PAYMENTS), 1, (short) 1),
                new NewTopic(EventStream.deadLetterTopic(EventStream.LEDGER), 1, (short) 1));
    }

    /** Stands for both services, whose paths are different. */
    @Bean(destroyMethod = "close")
    SourceStub sources() {
        return new SourceStub();
    }

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    DynamicPropertyRegistrar connections(PostgreSQLContainer postgres, KafkaContainer kafka, SourceStub sources) {
        return registry -> {
            registry.add("RECONCILIATION_DB_HOST", postgres::getHost);
            registry.add("POSTGRES_PORT", () -> postgres.getMappedPort(5432));
            registry.add("RECONCILIATION_DB_PASSWORD", () -> "test");
            registry.add("RECONCILIATION_DB_OWNER_PASSWORD", () -> "test");
            registry.add("PAYMENT_SERVICE_URL", sources::url);
            registry.add("LEDGER_SERVICE_URL", sources::url);
            registry.add("KAFKA_BOOTSTRAP_SERVERS", kafka::getBootstrapServers);
        };
    }

    @Bean
    ReconciliationDatabase reconciliationDatabase(PostgreSQLContainer postgres) {
        return new ReconciliationDatabase(postgres.getHost(), postgres.getMappedPort(5432));
    }
}
