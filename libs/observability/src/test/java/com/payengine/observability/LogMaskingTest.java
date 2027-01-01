package com.payengine.observability;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskingTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Key (email)=(ada.lovelace@example.com) already exists | Key (email)=(***) already exists
            Authorization: Bearer abcdefgh12345678                | Authorization: *** ***
            sent Basic cGF5bWVudDpzZWNyZXQ= to the service        | sent Basic *** to the service
            {"password":"hunter2","user":"ada"}                   | {"password":"***","user":"ada"}
            jdbc:postgresql://db/x?user=a&password=topsecret&b=c  | jdbc:postgresql://db/x?user=a&password=***&b=c
            Set-Cookie: PAYENGINE_SESSION=abc; csrf=def; Path=/   | Set-Cookie: ***
            Idempotency-Key: my-key-1                             | Idempotency-Key: ***
            METRICS_TOKEN=0123456789abcdef                        | METRICS_TOKEN=***
            """)
    void valuesThatNobodyShouldSeeAreReplaced(String text, String masked) {
        assertThat(LogMasking.mask(text)).isEqualTo(masked);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Payment event handled
            Retrying a posting after database contention
            /api/v1/payments/1f0c9a52-7c5b-4f4e-9f5b-0d9a8f1c2b3a
            2026-12-31T10:15:30.123Z
            """)
    void ordinaryTextStaysReadable(String text) {
        assertThat(LogMasking.mask(text)).isEqualTo(text);
    }

    @Test
    void theLogFileIsMaskedJson(@TempDir Path directory) throws Exception {
        // A test before this one may have started logging without a file, and it is only set up once.
        LoggingSystem.get(getClass().getClassLoader()).cleanUp();
        try (ConfigurableApplicationContext application = new SpringApplicationBuilder(TestApplication.class)
                .web(WebApplicationType.NONE).profiles("observability")
                .run("--LOG_DIRECTORY=" + directory, "--TRACING_ENABLED=false")) {
            Logger log = LoggerFactory.getLogger("test");
            MDC.put("correlationId", "correlation-1");
            log.atError().addKeyValue("customer", "ada@example.com").addKeyValue("durationMs", 12)
                    .setCause(new IllegalStateException("password=topsecret", new RuntimeException("ada@example.com")))
                    .log("Could not write to ada@example.com");
        }
        finally {
            MDC.clear();
            // Other tests of this JVM must not write into the directory that is deleted now.
            LoggingSystem.get(getClass().getClassLoader()).cleanUp();
        }

        List<String> lines = Files.readAllLines(directory.resolve("test-service.json"));
        JsonNode entry = lines.stream().map(line -> JsonMapper.shared().readTree(line))
                .filter(line -> line.path("message").asString("").startsWith("Could not write")).findFirst()
                .orElseThrow();
        assertThat(entry.toString()).doesNotContain("ada@", "topsecret");
        assertThat(entry.path("correlationId").asString()).isEqualTo("correlation-1");
        assertThat(entry.path("customer").asString()).isEqualTo("***");
        assertThat(entry.path("durationMs").asInt()).isEqualTo(12);
        assertThat(entry.at("/service/name").asString()).isEqualTo("test-service");
        assertThat(entry.at("/log/level").asString()).isEqualTo("ERROR");
        assertThat(entry.at("/error/type").asString()).isEqualTo("java.lang.IllegalStateException");
        assertThat(entry.at("/error/stack_trace").asString()).contains("LogMaskingTest", "password=***");
    }
}
