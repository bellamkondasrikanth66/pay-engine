package com.payengine.gateway;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

    /** Whoever copies the example and forgets to fill it in gets no gateway instead of an open one. */
    @Test
    void exampleForAServerIsSafeAndIncomplete() throws IOException {
        Path file = Path.of("../../infrastructure/deployment.env.example");
        Properties example = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            example.load(reader);
        }
        assertThat(example).containsEntry("LOCAL_DEVELOPMENT_ACCESS", "false")
                .containsEntry("SESSION_COOKIE_SECURE", "true").containsEntry("OPERATOR_MODE_ENABLED", "false");
        assertThat(example.stringPropertyNames()).filteredOn(name -> name.matches(".*(SECRET|PASSWORD)"))
                .hasSizeGreaterThan(15).allMatch(name -> example.getProperty(name).isEmpty());

        String[] arguments = Stream.concat(Stream.of("--server.port=0"), example.entrySet().stream()
                .map(setting -> "--" + setting.getKey() + "=" + setting.getValue())).toArray(String[]::new);
        assertThatThrownBy(() -> new SpringApplicationBuilder(ApiGatewayApplication.class).run(arguments).close())
                .hasStackTraceContaining("payengine.gateway.service-secret must be a random value");
    }
}
