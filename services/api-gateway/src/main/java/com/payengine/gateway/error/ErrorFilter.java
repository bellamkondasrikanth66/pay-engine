package com.payengine.gateway.error;

import java.net.URI;
import java.time.Instant;

import com.payengine.gateway.FilterOrder;
import com.payengine.gateway.correlation.CorrelationId;
import com.payengine.gateway.route.ApprovedEndpoints;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

/**
 * Turns every error of the gateway into a problem detail with the same properties that the services
 * use. A response that comes from a service is not an error here and stays as it is.
 */
@Component
@Order(FilterOrder.ERRORS)
class ErrorFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(ErrorFilter.class);

    private final JsonMapper json;

    private final MeterRegistry metrics;

    ErrorFilter(JsonMapper json, MeterRegistry metrics) {
        this.metrics = metrics;
        this.json = json.rebuild().addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class).build();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return chain.filter(exchange).onErrorResume(ex -> exchange.getResponse().isCommitted()
                ? Mono.error(ex) : respond(exchange, describe(exchange, ex)));
    }

    private ProblemDetail describe(ServerWebExchange exchange, Throwable ex) {
        if (ex instanceof GatewayException expected) {
            count(expected.error());
            ProblemDetail problem = problem(expected.error().status(), expected.error().title(),
                    expected.error().name(), expected.getMessage());
            addOutcome(exchange, expected.error(), problem);
            return problem;
        }
        // Raised by the framework, for example for a malformed header. Its message is for developers.
        if (ex instanceof ResponseStatusException rejected && rejected.getStatusCode().is4xxClientError()) {
            HttpStatusCode status = rejected.getStatusCode();
            HttpStatus known = HttpStatus.resolve(status.value());
            return known == null ? problem(HttpStatus.BAD_REQUEST, GatewayError.BAD_REQUEST)
                    : problem(known, known.getReasonPhrase(), known.name(), "The request cannot be processed.");
        }
        log.error("Unexpected error while handling a request", ex);
        count(GatewayError.INTERNAL_ERROR);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, GatewayError.INTERNAL_ERROR);
    }

    private void count(GatewayError error) {
        metrics.counter("payengine.gateway.errors", "code", error.name()).increment();
    }

    /** Says for a request that would change something whether it may have done so. */
    private static void addOutcome(ServerWebExchange exchange, GatewayError error, ProblemDetail problem) {
        ApprovedEndpoints.of(exchange).filter(endpoint -> !endpoint.isReadOnly()).ifPresent(endpoint -> {
            boolean unknown = error == GatewayError.GATEWAY_TIMEOUT || error == GatewayError.BAD_GATEWAY;
            problem.setProperty("outcome", unknown ? "UNKNOWN" : "NOT_PERFORMED");
        });
    }

    private static ProblemDetail problem(HttpStatus status, GatewayError error) {
        return problem(status, error.title(), error.name(), error == GatewayError.INTERNAL_ERROR
                ? "An unexpected error occurred." : "The request cannot be processed.");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }

    private Mono<Void> respond(ServerWebExchange exchange, ProblemDetail problem) {
        problem.setInstance(URI.create(exchange.getRequest().getURI().getRawPath()));
        problem.setProperty("timestamp", Instant.now());
        problem.setProperty("correlationId", CorrelationId.of(exchange));
        byte[] body = json.writeValueAsBytes(problem);
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(problem.getStatus()));
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().setContentLength(body.length);
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }
}
