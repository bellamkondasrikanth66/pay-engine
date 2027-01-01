package com.payengine.account.demo;

import java.time.Duration;
import java.time.Instant;

import com.payengine.observability.Committed;
import com.payengine.observability.SampledGauges;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How many demo workspaces there are, and how long visitors wait for them. */
@Component
class DemoMetrics {

    private final MeterRegistry registry;

    DemoMetrics(MeterRegistry registry, SampledGauges gauges, JdbcClient jdbc, DemoProperties demo) {
        this.registry = registry;
        // There are never more than a few dozen rows.
        gauges.from(() -> jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'PROVISIONING' AND expires_at > now()) AS preparing,
                    count(*) FILTER (WHERE status = 'READY' AND expires_at > now()) AS ready, count(*) AS stored
                FROM demo_workspaces
                """).query(Workspaces.class).single())
                .gauge("payengine.demo.workspaces.active", "Workspaces that visitors can use or wait for", null,
                        Tags.of("state", "PREPARING"), Workspaces::preparing)
                .gauge("payengine.demo.workspaces.active", "Workspaces that visitors can use or wait for", null,
                        Tags.of("state", "READY"), Workspaces::ready)
                .gauge("payengine.demo.workspaces.stored", "All workspaces whose records exist, also ended ones",
                        Workspaces::stored);
        // Registered at once, because an alert cannot see the first increase of a new counter.
        preparation("READY");
        preparation("FAILED");
        cleanup("REMOVED");
        cleanup("POSTPONED");
        Gauge.builder("payengine.demo.workspaces.limit", demo::maxActive).tag("kind", "ACTIVE").register(registry);
        Gauge.builder("payengine.demo.workspaces.limit", demo::maxStored).tag("kind", "STORED").register(registry);
    }

    /** @param reset whether it replaces another workspace of the same visitor */
    void requested(boolean reset) {
        Committed.count(() -> counter("payengine.demo.workspaces.requested", "origin", reset ? "RESET" : "LAUNCH")
                .increment());
    }

    void refused() {
        registry.counter("payengine.demo.workspaces.refused").increment();
    }

    void ended(End reason) {
        Committed.count(() -> counter("payengine.demo.workspaces.ended", "reason", reason.name()).increment());
    }

    void prepared(DemoTask task) {
        preparation("READY").record(Duration.between(task.createdAt(), Instant.now()));
    }

    /** The visitor sees an error instead of the workspace. */
    void givenUp(DemoTask task) {
        preparation("FAILED").record(Duration.between(task.createdAt(), Instant.now()));
    }

    void removed() {
        cleanup("REMOVED").increment();
    }

    void removalPostponed() {
        cleanup("POSTPONED").increment();
    }

    private Timer preparation(String outcome) {
        return Timer.builder("payengine.demo.preparation").tag("outcome", outcome)
                .description("From the request for a demo workspace until it is ready or given up")
                .register(registry);
    }

    private Counter cleanup(String outcome) {
        return counter("payengine.demo.cleanup", "outcome", outcome);
    }

    private Counter counter(String name, String tag, String value) {
        return registry.counter(name, tag, value);
    }

    enum End {
        /** The visitor has left. */
        EXIT,
        RESET,
        EXPIRED
    }

    record Workspaces(int preparing, int ready, int stored) {
    }
}
