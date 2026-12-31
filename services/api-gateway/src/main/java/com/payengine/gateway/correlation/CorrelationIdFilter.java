package com.payengine.gateway.correlation;

import com.payengine.gateway.FilterOrder;
import io.micrometer.context.ContextRegistry;
import org.slf4j.MDC;
import reactor.core.publisher.Mono;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

/**
 * Gives every request a correlation ID. It travels in the reactive context, from which Reactor
 * restores it on whatever thread continues the request, so log entries never mix up requests.
 */
@Component
@Order(FilterOrder.CORRELATION)
class CorrelationIdFilter implements WebFilter {

    CorrelationIdFilter() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(CorrelationId.LOG_FIELD,
                () -> MDC.get(CorrelationId.LOG_FIELD), id -> MDC.put(CorrelationId.LOG_FIELD, id),
                () -> MDC.remove(CorrelationId.LOG_FIELD));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String id = CorrelationId.fromHeader(exchange.getRequest().getHeaders().getFirst(CorrelationId.HEADER));
        exchange.getAttributes().put(CorrelationId.LOG_FIELD, id);
        exchange.getResponse().getHeaders().set(CorrelationId.HEADER, id);
        return chain.filter(exchange).contextWrite(context -> context.put(CorrelationId.LOG_FIELD, id));
    }
}
