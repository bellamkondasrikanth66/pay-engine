package com.payengine.workspace.access;

import java.net.URI;
import java.time.Instant;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Comes before the handlers of the services, which would report an unexpected error. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class DemoLimitHandler {

    @ExceptionHandler
    ProblemDetail handle(DemoLimitException ex, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Not possible in this demo");
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", ex.code());
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }
}
