package com.payengine.gateway.web;

import java.time.Duration;
import java.util.List;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.correlation.CorrelationId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

/** Lets pages of the approved websites call the gateway. Requests from any other page get 403. */
@Configuration(proxyBeanMethods = false)
class CorsFilterConfiguration {

    @Bean
    @Order(FilterOrder.CORS)
    CorsWebFilter corsFilter(GatewayProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE"));
        cors.setAllowedHeaders(List.of(HttpHeaders.ACCEPT, HttpHeaders.CONTENT_TYPE, "Idempotency-Key",
                CorrelationId.HEADER));
        cors.setExposedHeaders(List.of(HttpHeaders.LOCATION, HttpHeaders.RETRY_AFTER, "Idempotent-Replayed",
                CorrelationId.HEADER, "X-RateLimit-Limit", "X-RateLimit-Remaining", "X-RateLimit-Reset"));
        // Our own page reaches the gateway under its own address. No other one may use a visitor's session.
        cors.setAllowCredentials(false);
        cors.setMaxAge(Duration.ofMinutes(10));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return new CorsWebFilter(source);
    }
}
