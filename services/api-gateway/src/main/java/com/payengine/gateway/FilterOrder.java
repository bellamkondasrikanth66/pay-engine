package com.payengine.gateway;

import org.springframework.cloud.gateway.filter.NettyWriteResponseFilter;
import org.springframework.cloud.gateway.filter.RouteToRequestUrlFilter;
import org.springframework.core.Ordered;

/** The order in which a request passes the gateway's own filters. */
public final class FilterOrder {

    // For every request, also those that no route accepts.

    /** Outermost, so that everything that follows can log the ID. */
    public static final int CORRELATION = Ordered.HIGHEST_PRECEDENCE;

    public static final int METRICS = CORRELATION + 1;

    /** Before errors, because a browser hides a response without these headers from its page. */
    public static final int CORS = METRICS + 1;

    public static final int ERRORS = CORS + 1;

    // For approved requests only.

    /** Before anything is read or counted, because nobody else may ask for anything. */
    public static final int WORKSPACE = NettyWriteResponseFilter.WRITE_RESPONSE_FILTER_ORDER + 1;

    /** Before the rate limit, so that a request that nobody can process does not cost anything. */
    public static final int REQUEST_BODY = WORKSPACE + 1;

    /** After the body, so that a slow sender takes no room, and before anything asks Redis. */
    public static final int CONCURRENCY = REQUEST_BODY + 1;

    /** The last step before a service is involved in any way. */
    public static final int RATE_LIMIT = CONCURRENCY + 1;

    public static final int DOWNSTREAM_CALL = RouteToRequestUrlFilter.ROUTE_TO_URL_FILTER_ORDER + 1;

    private FilterOrder() {
    }
}
