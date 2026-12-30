package com.payengine.reconciliation.correlation;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;

/** Identifies one client request in the logs of every service that it or its events reach. */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";

    private static final String LOG_FIELD = "correlationId";

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private CorrelationId() {
    }

    /** The current request's ID, or a new one outside a request. */
    public static String current() {
        String current = MDC.get(LOG_FIELD);
        return current == null ? UUID.randomUUID().toString() : current;
    }

    /** A value that is not safe to log and forward is replaced. */
    static String fromHeader(String value) {
        return value != null && VALID.matcher(value).matches() ? value : UUID.randomUUID().toString();
    }

    /** Uses the ID for everything the action logs or sends, then restores the previous one. */
    public static Scope use(String correlationId) {
        String previous = MDC.get(LOG_FIELD);
        MDC.put(LOG_FIELD, correlationId);
        return () -> {
            if (previous == null) {
                MDC.remove(LOG_FIELD);
            }
            else {
                MDC.put(LOG_FIELD, previous);
            }
        };
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }
}
