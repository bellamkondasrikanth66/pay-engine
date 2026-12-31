package com.payengine.isolation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Applications start here as they do in an IDE or from another test: without anything that Maven
 * configures, and with the variables of a shell that has loaded the development settings.
 */
class TestIsolationTest {

    private static final Map<String, Object> DEVELOPMENT = Map.of(
            "EXAMPLE_DB_HOST", "localhost", "POSTGRES_PORT", "5433", "EXAMPLE_DB_NAME", "development_db",
            "EXAMPLE_DB_PASSWORD", "development", "KAFKA_BOOTSTRAP_SERVERS", "localhost:9092",
            "OTHER_SERVICE_URL", "http://localhost:8081", "SPRING_KAFKA_BOOTSTRAP_SERVERS", "localhost:9092",
            "SPRING_DATASOURCE_URL", "jdbc:postgresql://localhost:5433/development_db",
            "SPRING_DATA_REDIS_HOST", "localhost", "SPRING_PROFILES_ACTIVE", "local");

    @Configuration(proxyBeanMethods = false)
    static class Application {
    }

    @Test
    void inheritedVariablesHaveNoEffect() {
        try (ConfigurableApplicationContext application = start("--EXAMPLE_DB_PASSWORD=test")) {
            Environment environment = application.getEnvironment();

            assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("test");
            assertThat(environment.getProperty("EXAMPLE_DB_NAME")).isNull();
            assertThat(environment.getActiveProfiles()).isEmpty();
            assertThat(List.of(environment.getProperty("spring.datasource.url"),
                    environment.getProperty("spring.kafka.bootstrap-servers"),
                    environment.getProperty("spring.data.redis.host"), environment.getProperty("other.url")))
                    .noneMatch(address -> address.contains("localhost") || address.contains("5433")
                            || address.contains("127.0.0.1"));
        }
    }

    @Test
    void unnamedDependencyHasAnAddressThatCannotExist() {
        try (ConfigurableApplicationContext application = start()) {
            Environment environment = application.getEnvironment();

            assertThat(environment.getProperty("spring.datasource.url"))
                    .isEqualTo("jdbc:postgresql://test-must-name-this-dependency.invalid:5432/example_db");
            assertThat(environment.getProperty("spring.kafka.bootstrap-servers"))
                    .isEqualTo("test-must-name-this-dependency.invalid:9092");
            assertThat(environment.getProperty("other.url"))
                    .isEqualTo("http://test-must-name-this-dependency.invalid:8081/api");
            assertThat(environment.getProperty("other.retries")).isEqualTo("3");
        }
    }

    /** Containers and stubs are usually on this computer too, only at ports that the test chose. */
    @Test
    void whateverATestNamesIsUsed() {
        try (ConfigurableApplicationContext application = start("--EXAMPLE_DB_HOST=localhost",
                "--POSTGRES_PORT=32801", "--spring.kafka.bootstrap-servers=localhost:32802",
                "--OTHER_SERVICE_URL=http://localhost:32803")) {
            Environment environment = application.getEnvironment();

            assertThat(environment.getProperty("spring.datasource.url"))
                    .isEqualTo("jdbc:postgresql://localhost:32801/example_db");
            assertThat(environment.getProperty("spring.kafka.bootstrap-servers")).isEqualTo("localhost:32802");
            assertThat(environment.getProperty("other.url")).isEqualTo("http://localhost:32803/api");
        }
    }

    @Test
    void springBootsOwnDefaultsAreReplacedAsWell() {
        try (ConfigurableApplicationContext application = start("--spring.config.name=none")) {
            assertThat(application.getEnvironment().getProperty("spring.data.redis.host"))
                    .isEqualTo("test-must-name-this-dependency.invalid");
            assertThat(application.getEnvironment().getProperty("spring.kafka.bootstrap-servers"))
                    .isEqualTo("test-must-name-this-dependency.invalid:9092");
        }
    }

    /** An application that listens on this computer only does not depend on anything there. */
    @Test
    void ownAddressIsKept() {
        try (ConfigurableApplicationContext application = start("--spring.config.name=own-address")) {
            assertThat(application.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
        }
    }

    @Test
    void settingThatCannotBeRedirectedIsRefused() {
        assertThatThrownBy(() -> start("--spring.config.name=fixed-address").close())
                .hasMessageContaining("other.url").hasMessageContaining("always refers to this computer");
    }

    /** The protection works only for modules that have this library on their test classpath. */
    @Test
    void everyModuleThatStartsAnApplicationIsProtected() throws IOException {
        try (Stream<Path> modules = Stream.concat(Files.list(Path.of("..")), Files.list(Path.of("../../services")))) {
            assertThat(modules.filter(TestIsolationTest::startsApplications)
                    .filter(module -> !Files.exists(module.resolve("src/main/resources/META-INF/spring.factories"))))
                    .hasSizeGreaterThanOrEqualTo(9)
                    .allSatisfy(module -> assertThat(Files.readString(module.resolve("pom.xml")))
                            .containsPattern("<artifactId>test-isolation</artifactId>\\s*<scope>test</scope>"));
        }
    }

    private static boolean startsApplications(Path module) {
        return Files.exists(module.resolve("pom.xml")) && Files.exists(module.resolve("src/test"));
    }

    private static ConfigurableApplicationContext start(String... arguments) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        DEVELOPMENT));
        return new SpringApplicationBuilder(Application.class).environment(environment).web(WebApplicationType.NONE)
                .run(arguments);
    }
}
