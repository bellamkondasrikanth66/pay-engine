package com.payengine.gateway;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.yaml.snakeyaml.Yaml;

import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A gateway with a doubtful configuration does not start at all. */
class GatewayPropertiesTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            allowed-origins=*                               | must list single origins
            allowed-origins=http://localhost:5173/dashboard | must list single origins
            allowed-origins=https://*.example               | must list single origins
            services.payment.url=http://payment:8082/api    | must consist of scheme, host and port only
            concurrency.total=0                             | needs a total between 1 and 10000
            concurrency.reserved-for-changes=64             | a smaller reserve for changes
            concurrency.per-workspace=0                     | at least 1 for each workspace
            rate-limits.payment-creation.requests=0         | A rate limit needs
            rate-limits.payment-creation.burst=0            | A rate limit needs
            rate-limits.payment-creation.per=0s             | The period of a rate limit
            """)
    void unsafeSettingIsRefused(String setting, String message) {
        SpringApplicationBuilder gateway = new SpringApplicationBuilder(ApiGatewayApplication.class);

        assertThatThrownBy(() -> gateway.run("--server.port=0", "--payengine.gateway." + setting).close())
                .hasStackTraceContaining(message);
    }

    /** None of them binds to the public address, because the check comes first. */
    @ParameterizedTest
    @CsvSource({"--LOCAL_DEVELOPMENT_ACCESS=true, LOCAL_DEVELOPMENT_ACCESS=true opens",
            "--SESSION_COOKIE_SECURE=false, SESSION_COOKIE_SECURE=false lets"})
    void settingsForDevelopmentAreRefusedOnAServer(String setting, String message) {
        SpringApplicationBuilder gateway = new SpringApplicationBuilder(ApiGatewayApplication.class);
        String[] arguments = setting.contains("DEVELOPMENT")
                ? new String[] {"--server.port=0", "--API_GATEWAY_ADDRESS=0.0.0.0", setting}
                : new String[] {"--server.port=0", "--API_GATEWAY_ADDRESS=0.0.0.0", "--LOCAL_DEVELOPMENT_ACCESS=false",
                        setting};

        assertThatThrownBy(() -> gateway.run(arguments).close()).hasStackTraceContaining(message);
    }

    /** Whoever forgets the secrets gets no gateway instead of an open one. */
    @Test
    @SuppressWarnings("unchecked")
    void deploymentIsSafeAndDoesNotStartWithoutItsSecrets() throws IOException {
        Map<String, Object> gateway;
        try (Reader reader = Files.newBufferedReader(Path.of("../../docker-compose.deploy.yml"))) {
            Map<String, Map<String, Map<String, Object>>> file = new Yaml().load(reader);
            gateway = file.get("services").get("api-gateway");
        }
        Map<String, Object> environment = (Map<String, Object>) gateway.get("environment");
        List<String> secrets = (List<String>) gateway.get("secrets");
        // Written there as values, so no other file can change them.
        assertThat(environment).containsEntry("LOCAL_DEVELOPMENT_ACCESS", "false")
                .containsEntry("SESSION_COOKIE_SECURE", "true").containsEntry("OPERATOR_MODE_ENABLED", "false")
                .containsEntry("API_GATEWAY_ADDRESS", "0.0.0.0");
        assertThat(environment.keySet()).noneMatch(name -> name.matches(".*(SECRET|PASSWORD|TOKEN).*"));
        assertThat(secrets).contains("API_GATEWAY_SERVICE_SECRET", "REDIS_PASSWORD");

        Stream<String> settings = environment.entrySet().stream()
                .filter(setting -> !setting.getKey().equals("SPRING_CONFIG_IMPORT")
                        && !String.valueOf(setting.getValue()).contains("${"))
                .map(setting -> "--" + setting.getKey() + "=" + setting.getValue());
        Stream<String> missing = secrets.stream().map(name -> "--" + name + "=");
        String[] arguments = Stream.of(Stream.of("--server.port=0"), settings, missing).flatMap(part -> part)
                .toArray(String[]::new);
        assertThatThrownBy(() -> new SpringApplicationBuilder(ApiGatewayApplication.class).run(arguments).close())
                .hasStackTraceContaining("payengine.gateway.service-secret must be a random value");
    }
}
