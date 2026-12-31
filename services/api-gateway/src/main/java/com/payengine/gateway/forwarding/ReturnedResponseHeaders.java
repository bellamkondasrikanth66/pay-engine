package com.payengine.gateway.forwarding;

import java.net.URI;
import java.util.List;

import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Returns only what a client needs from a service's response headers. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class ReturnedResponseHeaders implements HttpHeadersFilter {

    private static final List<String> RETURNED = List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_LENGTH,
            HttpHeaders.ALLOW, HttpHeaders.RETRY_AFTER, "Idempotent-Replayed");

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        HttpHeaders headers = new HttpHeaders();
        for (String name : RETURNED) {
            List<String> values = input.get(name);
            if (values != null) {
                headers.put(name, values);
            }
        }
        String location = input.getFirst(HttpHeaders.LOCATION);
        if (location != null) {
            // The services write their own address. Without it, the path is valid at the gateway.
            headers.set(HttpHeaders.LOCATION, URI.create(location).getRawPath());
        }
        return headers;
    }

    @Override
    public boolean supports(Type type) {
        return type == Type.RESPONSE;
    }
}
