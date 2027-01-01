package com.payengine.gateway.route;

import java.util.List;
import java.util.Optional;

import com.payengine.gateway.ratelimit.RateCategory;

import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpMethod;
import org.springframework.web.server.ServerWebExchange;

import static com.payengine.gateway.ratelimit.RateCategory.ACCOUNT_CREATION;
import static com.payengine.gateway.ratelimit.RateCategory.FRAUD_ANALYTICS;
import static com.payengine.gateway.ratelimit.RateCategory.GENERAL_READ;
import static com.payengine.gateway.ratelimit.RateCategory.NOTIFICATION_READ;
import static com.payengine.gateway.ratelimit.RateCategory.NOTIFICATION_UPDATE;
import static com.payengine.gateway.ratelimit.RateCategory.PAYMENT_CREATION;
import static com.payengine.gateway.ratelimit.RateCategory.RECONCILIATION_ANALYTICS;
import static com.payengine.gateway.ratelimit.RateCategory.REFUND_CREATION;
import static com.payengine.gateway.ratelimit.RateCategory.SIMULATION_READ;
import static com.payengine.gateway.ratelimit.RateCategory.SIMULATION_START;
import static com.payengine.gateway.route.DownstreamService.ACCOUNT;
import static com.payengine.gateway.route.DownstreamService.FRAUD;
import static com.payengine.gateway.route.DownstreamService.LEDGER;
import static com.payengine.gateway.route.DownstreamService.NOTIFICATION;
import static com.payengine.gateway.route.DownstreamService.PAYMENT;
import static com.payengine.gateway.route.DownstreamService.RECONCILIATION;

/**
 * The complete list of what clients can reach. A new endpoint of a service stays unreachable until
 * somebody adds it here. Internal APIs, operator functions, fraud rules, account freezes and the
 * services' actuators are left out on purpose.
 */
public final class ApprovedEndpoints {

    static final String METADATA = "endpoint";

    public static final List<ApprovedEndpoint> ALL = List.of(
            create("/api/v1/customers", ACCOUNT, ACCOUNT_CREATION),
            read("/api/v1/customers/{id}", ACCOUNT, GENERAL_READ),
            create("/api/v1/accounts", ACCOUNT, ACCOUNT_CREATION),
            read("/api/v1/accounts", ACCOUNT, GENERAL_READ),
            read("/api/v1/accounts/{id}", ACCOUNT, GENERAL_READ),

            read("/api/v1/simulations", ACCOUNT, SIMULATION_READ),
            read("/api/v1/simulations/{scenario}", ACCOUNT, SIMULATION_READ),
            read("/api/v1/simulations/{scenario}/recording", ACCOUNT, SIMULATION_READ),
            create("/api/v1/simulations/{scenario}/runs", ACCOUNT, SIMULATION_START),
            read("/api/v1/simulation-runs", ACCOUNT, SIMULATION_READ),
            read("/api/v1/simulation-runs/{id}", ACCOUNT, SIMULATION_READ),

            create("/api/v1/payments", PAYMENT, PAYMENT_CREATION),
            read("/api/v1/payments", PAYMENT, GENERAL_READ),
            read("/api/v1/payments/summary", PAYMENT, GENERAL_READ),
            read("/api/v1/payments/timeline", PAYMENT, GENERAL_READ),
            read("/api/v1/payments/{id}", PAYMENT, GENERAL_READ),
            read("/api/v1/payments/{id}/history", PAYMENT, GENERAL_READ),
            create("/api/v1/payments/{id}/refund", PAYMENT, REFUND_CREATION),
            read("/api/v1/payments/{id}/refunds", PAYMENT, GENERAL_READ),
            read("/api/v1/refunds/{id}", PAYMENT, GENERAL_READ),

            read("/api/v1/ledger/balances", LEDGER, GENERAL_READ),
            read("/api/v1/ledger/accounts/{id}/balance", LEDGER, GENERAL_READ),
            read("/api/v1/ledger/accounts/{id}/entries", LEDGER, GENERAL_READ),
            read("/api/v1/ledger/transactions/{id}", LEDGER, GENERAL_READ),

            read("/api/v1/fraud/summary", FRAUD, FRAUD_ANALYTICS),
            read("/api/v1/fraud/alerts", FRAUD, FRAUD_ANALYTICS),
            read("/api/v1/fraud/alerts/{id}", FRAUD, FRAUD_ANALYTICS),

            read("/api/v1/notifications", NOTIFICATION, NOTIFICATION_READ),
            read("/api/v1/notifications/summary", NOTIFICATION, NOTIFICATION_READ),
            read("/api/v1/notifications/{id}", NOTIFICATION, NOTIFICATION_READ),
            read("/api/v1/notifications/accounts/{id}", NOTIFICATION, NOTIFICATION_READ),
            ApprovedEndpoint.of(HttpMethod.PATCH, "/api/v1/notifications/{id}/read", NOTIFICATION,
                    NOTIFICATION_UPDATE),

            read("/api/v1/reconciliation/summary", RECONCILIATION, RECONCILIATION_ANALYTICS));

    private ApprovedEndpoints() {
    }

    /** The endpoint that a request was routed to, if any. */
    public static Optional<ApprovedEndpoint> of(ServerWebExchange exchange) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        return Optional.ofNullable(route).map(found -> (ApprovedEndpoint) found.getMetadata().get(METADATA));
    }

    /** The same inside a gateway filter, which runs only for approved requests. */
    public static ApprovedEndpoint required(ServerWebExchange exchange) {
        return of(exchange).orElseThrow();
    }

    static List<HttpMethod> methodsFor(String rawPath) {
        return ALL.stream().filter(endpoint -> endpoint.hasPath(rawPath)).map(ApprovedEndpoint::method).toList();
    }

    private static ApprovedEndpoint read(String path, DownstreamService service, RateCategory category) {
        return ApprovedEndpoint.of(HttpMethod.GET, path, service, category);
    }

    private static ApprovedEndpoint create(String path, DownstreamService service, RateCategory category) {
        return ApprovedEndpoint.of(HttpMethod.POST, path, service, category);
    }
}
