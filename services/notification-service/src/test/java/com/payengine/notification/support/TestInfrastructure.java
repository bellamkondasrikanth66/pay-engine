package com.payengine.notification.support;

import java.nio.file.Path;

import org.apache.kafka.clients.admin.NewTopic;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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

    // Spring creates these topics before it starts the consumer.
    @Bean
    NewTopic paymentEventTopic() {
        return new NewTopic(PaymentEventStream.TOPIC, 3, (short) 1);
    }

    @Bean
    NewTopic deadLetterTopic() {
        return new NewTopic(PaymentEventStream.DEAD_LETTER_TOPIC, 1, (short) 1);
    }

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    DynamicPropertyRegistrar connections(PostgreSQLContainer postgres, KafkaContainer kafka) {
        return registry -> {
            registry.add("NOTIFICATION_DB_HOST", postgres::getHost);
            registry.add("POSTGRES_PORT", () -> postgres.getMappedPort(5432));
            registry.add("NOTIFICATION_DB_PASSWORD", () -> "test");
            registry.add("NOTIFICATION_DB_OWNER_PASSWORD", () -> "test");
            registry.add("KAFKA_BOOTSTRAP_SERVERS", kafka::getBootstrapServers);
        };
    }

    @Bean
    NotificationDatabase notificationDatabase(PostgreSQLContainer postgres) {
        return new NotificationDatabase(postgres.getHost(), postgres.getMappedPort(5432));
    }
}
