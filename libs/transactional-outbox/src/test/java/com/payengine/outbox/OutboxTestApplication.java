package com.payengine.outbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/** The smallest service that has an outbox, with a real database and broker. */
@SpringBootConfiguration
@EnableAutoConfiguration
class OutboxTestApplication {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.7-alpine3.25");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer("apache/kafka:4.4.0")
                .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m")
                .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    }

    @Bean
    MutableClock clock() {
        return new MutableClock();
    }

    /** Uses the migrations of a service that has an outbox. */
    @Bean
    JdbcTemplate database(DataSource dataSource) throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String role = jdbc.queryForObject("SELECT current_user", String.class);
        try (Stream<Path> files = Files.list(migration("payment-service", "V4").getParent())) {
            for (Path file : files.sorted(Comparator.comparingInt(OutboxTestApplication::versionOf)).toList()) {
                jdbc.execute(Files.readString(file, StandardCharsets.UTF_8).replace("${runtimeRole}", role));
            }
        }
        return jdbc;
    }

    private static int versionOf(Path migration) {
        String name = migration.getFileName().toString();
        return Integer.parseInt(name.substring(1, name.indexOf("__")));
    }

    static Path migration(String service, String version) {
        return Path.of("../../services", service, "src/main/resources/db/migration",
                version + "__create_outbox.sql");
    }
}
