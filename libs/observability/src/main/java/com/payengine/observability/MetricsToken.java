package com.payengine.observability;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Lets a collector read the metrics of this service, and nothing else. It is sent as a bearer token,
 * so it is safe only in a private network or with TLS.
 */
public final class MetricsToken {

    public static final String ENDPOINT = "/actuator/prometheus";

    private static final int SHORTEST = 32;

    private final byte[] expected;

    /** @param token empty if no collector may read the metrics */
    MetricsToken(String token) {
        if (!token.isEmpty() && (token.length() < SHORTEST || token.chars().distinct().count() < 8)) {
            throw new IllegalStateException("METRICS_TOKEN must be a random value of at least " + SHORTEST
                    + " characters. Run ./scripts/init-env.sh to create one, or leave it empty");
        }
        this.expected = token.isEmpty() ? null : bytes("Bearer " + token);
    }

    /** @param authorization the header of that name, or null */
    public boolean isIn(String authorization) {
        return expected != null && authorization != null && MessageDigest.isEqual(expected, bytes(authorization));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** Keeps the token out of logs. */
    @Override
    public String toString() {
        return "MetricsToken[" + (expected == null ? "none" : "set") + "]";
    }
}
