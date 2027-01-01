package com.payengine.gateway.forwarding;

import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Drops the trace that a client claims to belong to. This runs before the framework adds the
 * gateway's own one, so whatever is forwarded was decided here.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class ExternalTraceHeaders implements HttpHeadersFilter {

    static final String TRACE_HEADER = "traceparent";

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(input);
        headers.remove(TRACE_HEADER);
        return headers;
    }

    @Override
    public boolean supports(Type type) {
        return type == Type.REQUEST;
    }
}
