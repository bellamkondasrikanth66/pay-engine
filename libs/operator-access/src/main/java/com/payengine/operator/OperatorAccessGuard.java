package com.payengine.operator;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Checks every request to an {@link OperatorOnly} function before anything else in the request
 * is looked at. This protects a demonstration on one computer. It is not a replacement for
 * the authentication and roles that a production system needs.
 */
class OperatorAccessGuard implements HandlerInterceptor {

    static final String OPERATOR_ATTRIBUTE = Operator.class.getName();

    private static final Logger log = LoggerFactory.getLogger(OperatorAccessGuard.class);

    /** Added by proxies, such as an API gateway that would make this function reachable from outside. */
    private static final List<String> PROXY_HEADERS = List.of("Forwarded", "Via", "X-Forwarded-For",
            "X-Forwarded-Host", "X-Forwarded-Port", "X-Forwarded-Prefix", "X-Forwarded-Proto", "X-Real-IP");

    /** Any other name could be a website's that was made to point to this computer. */
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1",
            "0:0:0:0:0:0:0:1", "[0:0:0:0:0:0:0:1]");

    private final OperatorProperties properties;

    private final MeterRegistry metrics;

    private final JsonMapper json;

    private final byte[] expectedCredentials;

    OperatorAccessGuard(OperatorProperties properties, MeterRegistry metrics, JsonMapper json) {
        this.properties = properties;
        this.metrics = metrics;
        this.json = json;
        this.expectedCredentials = digest(properties.name() + ":" + properties.password());
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!(handler instanceof HandlerMethod method) || !isProtected(method)) {
            return true;
        }
        AccessDenial denial = check(request);
        if (denial == null) {
            request.setAttribute(OPERATOR_ATTRIBUTE, new Operator(properties.name()));
            return true;
        }
        metrics.counter("payengine.operator.access.denied", "reason", denial.name()).increment();
        log.atWarn().addKeyValue("reason", denial).addKeyValue("method", request.getMethod())
                .addKeyValue("path", request.getRequestURI()).log("Operator access denied");
        refuse(request, response, denial);
        return false;
    }

    private static boolean isProtected(HandlerMethod method) {
        return method.hasMethodAnnotation(OperatorOnly.class)
                || AnnotatedElementUtils.hasAnnotation(method.getBeanType(), OperatorOnly.class);
    }

    private AccessDenial check(HttpServletRequest request) {
        if (!properties.enabled()) {
            return AccessDenial.OPERATOR_MODE_DISABLED;
        }
        if (!isLocal(request)) {
            return AccessDenial.OPERATOR_ACCESS_LOCAL_ONLY;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null) {
            return AccessDenial.OPERATOR_CREDENTIALS_REQUIRED;
        }
        return hasValidCredentials(authorization) ? null : AccessDenial.OPERATOR_CREDENTIALS_INVALID;
    }

    private static boolean isLocal(HttpServletRequest request) {
        try {
            return InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()
                    && LOCAL_NAMES.contains(request.getServerName())
                    && PROXY_HEADERS.stream().allMatch(name -> request.getHeader(name) == null);
        }
        catch (UnknownHostException ex) {
            return false;
        }
    }

    /** Takes equally long for every wrong value, so the time says nothing about the right one. */
    private boolean hasValidCredentials(String authorization) {
        if (!authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return false;
        }
        try {
            String credentials = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                    StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expectedCredentials, digest(credentials));
        }
        catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response, AccessDenial denial)
            throws Exception {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(denial.status(), denial.detail());
        problem.setTitle(denial.title());
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", denial.status().value() == 401
                ? AccessDenial.OPERATOR_CREDENTIALS_REQUIRED.name() : denial.name());
        problem.setProperty("timestamp", Instant.now());
        response.setStatus(denial.status().value());
        if (denial.status().value() == 401) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"PayEngine operator\"");
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(json.writeValueAsBytes(problem));
    }
}
