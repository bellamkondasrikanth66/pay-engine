package com.payengine.account.simulation;

import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import com.payengine.observability.SampledGauges;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Uses the scenarios of the catalog as labels, which are few and cannot be chosen freely. */
@Component
class SimulationMetrics {

    private final MeterRegistry registry;

    SimulationMetrics(MeterRegistry registry, SampledGauges gauges, JdbcClient jdbc,
            SimulationProperties simulations, SimulationCatalog catalog) {
        this.registry = registry;
        // Registered at once, because nobody can see that a counter has grown if it starts with its first value.
        catalog.definitions().forEach(simulation -> Stream.of(SimulationStatus.values())
                .filter(SimulationStatus::isFinal).forEach(result -> duration(simulation, result)));
        // Only reads the small index of the unfinished runs.
        gauges.from(() -> WorkspaceContext.acrossAll(() -> jdbc.sql("""
                SELECT count(*) FILTER (WHERE status <> 'PENDING_RECOVERY') AS active,
                    count(*) FILTER (WHERE status = 'PENDING_RECOVERY') AS waiting
                FROM simulation_runs WHERE next_attempt_at IS NOT NULL
                """).query(Unfinished.class).single()))
                .gauge("payengine.simulations.unfinished", "Simulations without a result yet", null,
                        Tags.of("state", "ACTIVE"), Unfinished::active)
                .gauge("payengine.simulations.unfinished", "Simulations without a result yet", null,
                        Tags.of("state", "PENDING_RECOVERY"), Unfinished::waiting);
        Gauge.builder("payengine.simulations.limit", simulations::maxRunning).register(registry);
    }

    void requested(SimulationDefinition definition) {
        registry.counter("payengine.simulations.requested", "scenario", definition.id(), "execution",
                definition.executionType().name()).increment();
    }

    /** @param code one of the stable codes of the API */
    void refused(String code) {
        registry.counter("payengine.simulations.refused", "code", code).increment();
    }

    void finished(SimulationDefinition definition, SimulationTask task, SimulationStatus result) {
        duration(definition, result).record(Duration.between(task.createdAt(), Instant.now()));
    }

    private Timer duration(SimulationDefinition definition, SimulationStatus result) {
        return Timer.builder("payengine.simulations.duration").tag("scenario", definition.id())
                .tag("execution", definition.executionType().name()).tag("result", result.name())
                .description("From the request for a simulation until its result").register(registry);
    }

    record Unfinished(int active, int waiting) {
    }
}
