package com.payengine.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.payengine.gateway.ratelimit.RateCategory;
import com.payengine.gateway.route.DownstreamService;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;
import org.springframework.util.unit.DataSize;

/** Everything is checked at startup, so that a missing limit can never mean "unlimited". */
@ConfigurationProperties("payengine.gateway")
public record GatewayProperties(
        List<String> allowedOrigins,
        DataSize maxRequestSize,
        Duration requestBodyTimeout,
        Map<DownstreamService, Service> services,
        CircuitBreaker circuitBreaker,
        Duration rateLimiterTimeout,
        Map<RateCategory, Quota> rateLimits) {

    public GatewayProperties {
        for (String origin : allowedOrigins) {
            Assert.isTrue(origin.matches("https?://[A-Za-z0-9.-]+(:[0-9]+)?"),
                    () -> "payengine.gateway.allowed-origins must list single origins such as "
                            + "http://localhost:5173, but contains " + origin);
        }
        for (DownstreamService service : DownstreamService.values()) {
            Assert.isTrue(services.containsKey(service), () -> "payengine.gateway.services lacks " + service);
        }
        for (RateCategory category : RateCategory.values()) {
            Assert.isTrue(rateLimits.containsKey(category), () -> "payengine.gateway.rate-limits lacks " + category);
        }
    }

    /**
     * @param readTimeout the longest wait for the response to a request that only reads
     * @param writeTimeout the same for a request that changes something
     */
    public record Service(URI url, Duration connectTimeout, Duration readTimeout, Duration writeTimeout) {

        public Service {
            Assert.isTrue(url.getHost() != null && (url.getPath() == null || url.getPath().isEmpty()),
                    () -> "The URL of a service must consist of scheme, host and port only, but is " + url);
        }
    }

    /**
     * @param calls how many of the latest calls are considered
     * @param failureRate the percentage of failures that opens the circuit
     * @param trialCalls how many calls decide whether it closes again
     */
    public record CircuitBreaker(int calls, int minimumCalls, float failureRate, Duration openDuration,
            int trialCalls) {
    }

    /**
     * @param requests how many requests become available in each period
     * @param burst how many a client can save up and then send at once
     */
    public record Quota(int requests, Duration per, int burst) {

        /** Within these limits, the script calculates with exact whole numbers. */
        public Quota {
            Assert.isTrue(requests >= 1 && requests <= 1_000_000 && burst >= 1 && burst <= 10_000,
                    "A rate limit needs between 1 and 1000000 requests and a burst between 1 and 10000");
            Assert.isTrue(per.compareTo(Duration.ofSeconds(1)) >= 0 && per.compareTo(Duration.ofDays(1)) <= 0,
                    "The period of a rate limit must be between one second and one day");
        }
    }
}
