package com.payengine.gateway;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;

import org.junit.jupiter.api.Test;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A test that forgets to name Redis or a service, in Maven or in an IDE. The development ones have
 * the default addresses of the gateway, and must not be used instead.
 */
class UnnamedDependenciesTest {

    @Test
    void gatewayFallsBackNeitherToTheDevelopmentRedisNorToItsServices() throws Exception {
        try (ConfigurableApplicationContext gateway = new SpringApplicationBuilder(ApiGatewayApplication.class)
                .run("--server.port=0")) {
            assertThat(gateway.getEnvironment().getProperty("spring.data.redis.host"))
                    .isEqualTo("test-must-name-this-dependency.invalid");
            assertThat(gateway.getBean(GatewayProperties.class).services().values())
                    .allMatch(service -> service.url().getHost().equals("test-must-name-this-dependency.invalid"));

            HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:%s/api/v1/payments".formatted(
                            gateway.getEnvironment().getProperty("local.server.port"))))
                    .header("X-Development-Access", "true").build(),
                    BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).contains("RATE_LIMITER_UNAVAILABLE");
        }
    }
}
