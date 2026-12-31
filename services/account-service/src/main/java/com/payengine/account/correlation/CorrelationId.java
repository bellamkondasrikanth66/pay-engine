package com.payengine.account.correlation;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;

/** Identifies one client request in the logs of every service that it reaches. */
final class CorrelationId {

    static final String HEADER = "X-Correlation-Id";

    private static final String LOG_FIELD = "correlationId";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private CorrelationId() {
    }

    /** A value that is not safe to log is replaced. */
    static String fromHeader(String value) {
        return value != null && VALID.matcher(value).matches() ? value : UUID.randomUUID().toString();
    }

    /** Adds the ID to everything that is logged until the request ends. */
    static MDC.MDCCloseable use(String correlationId) {
        return MDC.putCloseable(LOG_FIELD, correlationId);
    }
}
