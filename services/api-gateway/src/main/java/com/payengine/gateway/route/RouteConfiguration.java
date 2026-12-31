package com.payengine.gateway.route;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.support.RouteMetadataUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.server.WebHandler;

@Configuration(proxyBeanMethods = false)
class RouteConfiguration {

    /** One route for each approved endpoint. */
    @Bean
    RouteLocator approvedRoutes(GatewayProperties properties) {
        List<Route> routes = ApprovedEndpoints.ALL.stream()
                .map(endpoint -> route(endpoint, properties.services().get(endpoint.service()))).toList();
        return () -> Flux.fromIterable(routes);
    }

    private static Route route(ApprovedEndpoint endpoint, GatewayProperties.Service service) {
        return Route.async().id(endpoint.toString()).uri(service.url())
                .predicate(exchange -> endpoint.method().equals(exchange.getRequest().getMethod())
                        && endpoint.hasPath(exchange.getRequest().getURI().getRawPath()))
                .metadata(ApprovedEndpoints.METADATA, endpoint)
                .metadata(RouteMetadataUtils.CONNECT_TIMEOUT_ATTR, (int) service.connectTimeout().toMillis())
                .metadata(RouteMetadataUtils.RESPONSE_TIMEOUT_ATTR,
                        (endpoint.isReadOnly() ? service.readTimeout() : service.writeTimeout()).toMillis())
                .build();
    }

    /** Answers everything that is left over after the routes and the gateway's own actuator. */
    @Bean
    SimpleUrlHandlerMapping unsupportedRequests() {
        WebHandler refuse = exchange -> {
            List<HttpMethod> supported = ApprovedEndpoints.methodsFor(exchange.getRequest().getURI().getRawPath());
            if (supported.isEmpty()) {
                return Mono.error(new GatewayException(GatewayError.ENDPOINT_NOT_AVAILABLE,
                        "This endpoint does not exist or is not available through the gateway."));
            }
            exchange.getResponse().getHeaders().setAllow(Set.copyOf(supported));
            return Mono.error(new GatewayException(GatewayError.METHOD_NOT_ALLOWED,
                    "The endpoint does not support this method."));
        };
        return new SimpleUrlHandlerMapping(Map.of("/**", refuse), Ordered.LOWEST_PRECEDENCE);
    }
}
