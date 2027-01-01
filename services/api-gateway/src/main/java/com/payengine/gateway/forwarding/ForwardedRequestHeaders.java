package com.payengine.gateway.forwarding;

import java.util.List;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.correlation.CorrelationId;
import com.payengine.gateway.workspace.RequestWorkspace;

import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Passes on only what a service needs. Everything else stays here, whatever its name is: credentials
 * of operators, cookies, forwarded addresses and invented identities.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class ForwardedRequestHeaders implements HttpHeadersFilter {

    static final String WORKSPACE_HEADER = "X-Workspace-Id";

    private static final List<String> FORWARDED = List.of(HttpHeaders.ACCEPT, HttpHeaders.CONTENT_TYPE,
            HttpHeaders.CONTENT_LENGTH, "Idempotency-Key", ExternalTraceHeaders.TRACE_HEADER);

    private final String serviceSecret;

    ForwardedRequestHeaders(GatewayProperties properties) {
        this.serviceSecret = properties.serviceSecret();
    }

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        HttpHeaders headers = new HttpHeaders();
        for (String name : FORWARDED) {
            List<String> values = input.get(name);
            if (values != null) {
                headers.put(name, values);
            }
        }
        headers.set(CorrelationId.HEADER, CorrelationId.of(exchange));
        // Who is calling and for whom. The services accept both from known callers only.
        headers.setBasicAuth("api-gateway", serviceSecret);
        headers.set(WORKSPACE_HEADER, RequestWorkspace.of(exchange).toString());
        // Operator functions refuse every request that came through a proxy. If one of them were ever
        // approved here by mistake, it would still be protected.
        headers.set(HttpHeaders.VIA, "1.1 api-gateway");
        return headers;
    }

    @Override
    public boolean supports(Type type) {
        return type == Type.REQUEST;
    }
}
