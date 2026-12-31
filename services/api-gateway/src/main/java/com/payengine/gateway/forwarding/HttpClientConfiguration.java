package com.payengine.gateway.forwarding;

import java.time.Duration;
import java.util.Comparator;
import java.util.stream.Stream;

import com.payengine.gateway.GatewayProperties;
import io.netty.resolver.DefaultAddressResolverGroup;

import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class HttpClientConfiguration {

    /**
     * Reactor Netty silently repeats a request, whatever its method, if the connection breaks
     * before the response. The first attempt may have been carried out already, so that is switched off.
     */
    @Bean
    HttpClientCustomizer sendOnce() {
        return client -> client.disableRetry(true);
    }

    /** Finds the names that the operating system knows, like {@code localhost} and those of containers. */
    @Bean
    HttpClientCustomizer systemNameResolution() {
        return client -> client.resolver(DefaultAddressResolverGroup.INSTANCE);
    }

    /** The timeouts of the routes end with the response headers. This one also covers a stuck body. */
    @Bean
    HttpClientCustomizer limitResponseBody(GatewayProperties properties) {
        Duration longest = properties.services().values().stream()
                .flatMap(service -> Stream.of(service.readTimeout(), service.writeTimeout()))
                .max(Comparator.naturalOrder()).orElseThrow();
        return client -> client.responseTimeout(longest.plusSeconds(1));
    }
}
