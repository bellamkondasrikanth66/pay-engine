package com.payengine.gateway.correlation;

import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.web.server.ServerWebExchange;

/** Identifies one client request in the logs of every service it touches. */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";

    static final String LOG_FIELD = "correlationId";

    /** The same rule as in the services, which would otherwise replace the ID. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private CorrelationId() {
    }

    public static String of(ServerWebExchange exchange) {
        return exchange.getRequiredAttribute(LOG_FIELD);
    }

    /** A value that is not safe to log and forward is replaced. */
    static String fromHeader(String value) {
        return value != null && VALID.matcher(value).matches() ? value : UUID.randomUUID().toString();
    }
}
