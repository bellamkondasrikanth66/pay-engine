package com.payengine.gateway.route;

import java.util.regex.Pattern;

import com.payengine.gateway.ratelimit.RateCategory;

import org.springframework.http.HttpMethod;

/**
 * One operation that clients may use.
 *
 * @param path in which {@code {id}} stands for a UUID and {@code {scenario}} for words with hyphens, and for
 *             nothing else
 */
public record ApprovedEndpoint(HttpMethod method, String path, DownstreamService service, RateCategory category,
        Pattern pattern) {

    private static final String UUID = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";

    private static final String SCENARIO = "[a-z]{1,20}(-[a-z]{1,20}){0,3}";

    static ApprovedEndpoint of(HttpMethod method, String path, DownstreamService service, RateCategory category) {
        return new ApprovedEndpoint(method, path, service, category,
                Pattern.compile(path.replace(".", "\\.").replace("{id}", UUID).replace("{scenario}", SCENARIO)));
    }

    /**
     * @param rawPath as the client sent it. An encoded or otherwise unusual spelling does not match,
     * so a service can never understand a path differently from the gateway
     */
    boolean hasPath(String rawPath) {
        return pattern.matcher(rawPath).matches();
    }

    public boolean isReadOnly() {
        return method.equals(HttpMethod.GET);
    }

    /** Every endpoint that creates something expects JSON, and no other endpoint expects a body. */
    public boolean acceptsBody() {
        return method.equals(HttpMethod.POST);
    }

    /** Whether the service recognises a repeated request by its idempotency key. */
    public boolean isIdempotent() {
        return switch (category) {
            case PAYMENT_CREATION, REFUND_CREATION, SIMULATION_START -> true;
            default -> false;
        };
    }

    @Override
    public String toString() {
        return method + " " + path;
    }
}
