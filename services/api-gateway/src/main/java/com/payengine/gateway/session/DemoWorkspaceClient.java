package com.payengine.gateway.session;

import java.util.Map;
import java.util.UUID;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.correlation.CorrelationId;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.DownstreamService;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;

/**
 * Asks the account service for workspaces. All of its operations can be repeated, so a visitor who
 * gets an error can simply try again.
 */
@Component
class DemoWorkspaceClient {

    private static final Logger log = LoggerFactory.getLogger(DemoWorkspaceClient.class);

    private static final String PATH = "/internal/v1/demo-workspaces";

    private static final ParameterizedTypeReference<Map<String, Object>> PROBLEM =
            new ParameterizedTypeReference<>() {
            };

    private final WebClient http;

    private final GatewayProperties.Service service;

    DemoWorkspaceClient(HttpClient client, GatewayProperties properties, ObservationRegistry observations) {
        this.service = properties.services().get(DownstreamService.ACCOUNT);
        this.http = WebClient.builder()
                .baseUrl(service.url().toString())
                .clientConnector(new ReactorClientHttpConnector(client))
                .defaultHeaders(headers -> headers.setBasicAuth("api-gateway", properties.serviceSecret()))
                .observationRegistry(observations)
                .build();
    }

    /** Empty if nobody has launched a demo with this key. */
    Mono<DemoWorkspace> findLaunch(ServerWebExchange exchange, String key) {
        return call(exchange, HttpMethod.GET, "/launches/{key}", key);
    }

    Mono<DemoWorkspace> launch(ServerWebExchange exchange, String key) {
        return call(exchange, HttpMethod.PUT, "/launches/{key}", key);
    }

    /** Empty if the workspace does not exist any more. */
    Mono<DemoWorkspace> get(ServerWebExchange exchange, UUID id) {
        return call(exchange, HttpMethod.GET, "/{id}", id);
    }

    Mono<DemoWorkspace> extend(ServerWebExchange exchange, UUID id) {
        return call(exchange, HttpMethod.POST, "/{id}/extension", id);
    }

    Mono<DemoWorkspace> replace(ServerWebExchange exchange, UUID id) {
        return call(exchange, HttpMethod.POST, "/{id}/replacement", id);
    }

    Mono<Void> retire(ServerWebExchange exchange, UUID id) {
        return call(exchange, HttpMethod.POST, "/{id}/retirement", id).then();
    }

    private Mono<DemoWorkspace> call(ServerWebExchange exchange, HttpMethod method, String path, Object variable) {
        return http.method(method).uri(PATH + path, variable)
                .header(CorrelationId.HEADER, CorrelationId.of(exchange))
                .exchangeToMono(this::read)
                .timeout(method == HttpMethod.GET ? service.readTimeout() : service.writeTimeout())
                .onErrorMap(ex -> !(ex instanceof GatewayException), this::unavailable);
    }

    private Mono<DemoWorkspace> read(ClientResponse response) {
        if (response.statusCode().is2xxSuccessful()) {
            return response.bodyToMono(DemoWorkspace.class);
        }
        if (response.statusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
            return response.releaseBody().then(Mono.empty());
        }
        return response.bodyToMono(PROBLEM).defaultIfEmpty(Map.of()).flatMap(problem -> {
            String detail = String.valueOf(problem.get("detail"));
            return Mono.error(switch (String.valueOf(problem.get("code"))) {
                case "DEMO_CAPACITY_REACHED" -> new GatewayException(GatewayError.DEMO_CAPACITY_REACHED, detail);
                case "LAUNCH_OUTDATED" -> new GatewayException(GatewayError.LAUNCH_OUTDATED, detail);
                case "WORKSPACE_ENDED" -> new GatewayException(GatewayError.SESSION_REQUIRED, detail);
                default -> new IllegalStateException("Status " + response.statusCode().value());
            });
        });
    }

    private GatewayException unavailable(Throwable ex) {
        log.atWarn().addKeyValue("reason", ex.getClass().getSimpleName()).setCause(ex)
                .log("Demo workspaces are not available");
        return new GatewayException(GatewayError.SERVICE_UNAVAILABLE,
                "Demo workspaces are not available at the moment. Try again later.", ex);
    }
}
