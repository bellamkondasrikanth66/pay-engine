package com.payengine.workspace.access;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

/** Why a request was refused before the service looked at it. The name is also the error code. */
enum AccessProblem {
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Authentication required",
            "Only known services can call this address."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied", "This caller may not use this function."),
    WORKSPACE_REQUIRED(HttpStatus.BAD_REQUEST, "Workspace required",
            "The request does not say which workspace it is for."),
    WORKSPACE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Workspace not allowed",
            "This caller may not use the development workspace.");

    private static final Logger log = LoggerFactory.getLogger(AccessProblem.class);

    private final HttpStatus status;

    private final String title;

    private final String detail;

    AccessProblem(HttpStatus status, String title, String detail) {
        this.status = status;
        this.title = title;
        this.detail = detail;
    }

    void send(HttpServletRequest request, HttpServletResponse response, JsonMapper json) throws IOException {
        log.atWarn().addKeyValue("reason", name()).addKeyValue("method", request.getMethod())
                .addKeyValue("path", request.getRequestURI()).log("Request refused");
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", name());
        problem.setProperty("timestamp", Instant.now());
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(json.writeValueAsBytes(problem));
    }
}
