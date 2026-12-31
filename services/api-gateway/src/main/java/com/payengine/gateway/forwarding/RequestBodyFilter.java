package com.payengine.gateway.forwarding;

import java.util.concurrent.TimeoutException;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.route.ApprovedEndpoints;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Receives the whole body before anything else happens. A service therefore never sees a part of a
 * request, whether the client sends too much, is too slow or disconnects.
 */
@Component
@Order(FilterOrder.REQUEST_BODY)
class RequestBodyFilter implements GlobalFilter {

    private final GatewayProperties properties;

    private final int maxBytes;

    RequestBodyFilter(GatewayProperties properties) {
        this.properties = properties;
        this.maxBytes = Math.toIntExact(properties.maxRequestSize().toBytes());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        if (request.getHeaders().getContentLength() > maxBytes) {
            return Mono.error(tooLarge());
        }
        boolean acceptsBody = ApprovedEndpoints.required(exchange).acceptsBody();
        if (acceptsBody && !isJson(request.getHeaders())) {
            return Mono.error(new GatewayException(GatewayError.UNSUPPORTED_MEDIA_TYPE,
                    "The request body must have the content type application/json."));
        }
        return DataBufferUtils.join(request.getBody(), maxBytes).map(RequestBodyFilter::toBytes)
                .defaultIfEmpty(new byte[0])
                .timeout(properties.requestBodyTimeout())
                .onErrorMap(DataBufferLimitException.class, ex -> tooLarge())
                .onErrorMap(TimeoutException.class, ex -> new GatewayException(GatewayError.REQUEST_TIMEOUT,
                        "The request body was not received in time."))
                .flatMap(body -> chain.filter(exchange.mutate()
                        .request(withBody(exchange, acceptsBody ? body : new byte[0])).build()));
    }

    private static boolean isJson(HttpHeaders headers) {
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType());
        }
        catch (InvalidMediaTypeException ex) {
            return false;
        }
    }

    private static byte[] toBytes(DataBuffer buffer) {
        byte[] bytes = new byte[buffer.readableByteCount()];
        buffer.read(bytes);
        DataBufferUtils.release(buffer);
        return bytes;
    }

    private static ServerHttpRequest withBody(ServerWebExchange exchange, byte[] body) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(exchange.getRequest().getHeaders());
        headers.remove(HttpHeaders.TRANSFER_ENCODING);
        if (body.length == 0) {
            headers.remove(HttpHeaders.CONTENT_LENGTH);
        }
        else {
            headers.setContentLength(body.length);
        }
        return new ServerHttpRequestDecorator(exchange.getRequest()) {

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public Flux<DataBuffer> getBody() {
                return body.length == 0 ? Flux.empty()
                        : Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(body)));
            }
        };
    }

    private GatewayException tooLarge() {
        return new GatewayException(GatewayError.CONTENT_TOO_LARGE,
                "The request body must not be larger than " + maxBytes + " bytes.");
    }
}
