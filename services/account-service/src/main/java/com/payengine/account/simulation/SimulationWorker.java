package com.payengine.account.simulation;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.correlation.CorrelationId;
import com.payengine.account.demo.DemoLabs;
import com.payengine.account.demo.DemoStepException;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Executes runs. Whatever goes wrong here never decides about money: the payment service finishes
 * its payments by itself, and a run without a proof is called inconclusive.
 */
@Component
class SimulationWorker {

    private static final Logger log = LoggerFactory.getLogger(SimulationWorker.class);

    private static final Duration EARLY = Duration.ofSeconds(30);

    private final SimulationTasks tasks;

    private final SimulationCatalog catalog;

    private final DemoLabs labs;

    private final SimulationProperties simulations;

    private final SimulationMetrics metrics;

    private final Spans spans;

    SimulationWorker(SimulationTasks tasks, SimulationCatalog catalog, DemoLabs labs,
            SimulationProperties simulations, SimulationMetrics metrics, Spans spans) {
        this.tasks = tasks;
        this.catalog = catalog;
        this.labs = labs;
        this.simulations = simulations;
        this.metrics = metrics;
        this.spans = spans;
    }

    /** @return false if no run is due */
    boolean runNext() {
        Optional<SimulationTask> task = tasks.claimNext();
        task.ifPresent(this::execute);
        return task.isPresent();
    }

    void execute(SimulationTask task) {
        // The run's ID connects everything that it causes in the logs and histories of all services.
        try (CorrelationId.Scope correlation = CorrelationId.use(task.id().toString());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(task.workspaceId());
                Spans.Scope span = spans.later("simulation.execute", task.cause())) {
            span.tag("scenario", task.scenario()).tag("attempt", task.attempt());
            try {
                carryOut(task);
            }
            catch (NotYetException ex) {
                // Most recoveries take a few seconds. Whatever takes longer is asked about less often.
                boolean early = Instant.now().isBefore(task.createdAt().plus(EARLY));
                tasks.continueLater(task, simulations.retryDelay().multipliedBy(early ? 1 : 5), ex.waitingFor(), null);
            }
            catch (SimulationEndedException ex) {
                finish(task, SimulationStatus.INCONCLUSIVE, ex.problem());
            }
            catch (LeaseLostException ex) {
                log.atWarn().addKeyValue("simulationId", task.id()).log("Another worker took over a simulation");
            }
            catch (DemoStepException ex) {
                retry(task, SimulationProblem.SERVICE_UNAVAILABLE, ex.code(), ex.getCause());
            }
            catch (RuntimeException ex) {
                retry(task, SimulationProblem.UNEXPECTED_ERROR, "UNEXPECTED_ERROR", ex);
            }
        }
    }

    private void carryOut(SimulationTask task) {
        if (!labs.isVisitorPresent()) {
            throw new SimulationEndedException(SimulationProblem.WORKSPACE_ENDED);
        }
        Simulation simulation = catalog.get(task.scenario());
        UUID lab = labs.find().orElseThrow();
        Execution execution = new Execution(task, simulation.definition(), tasks, labs, lab, simulations);
        simulation.run(execution);
        finish(task, execution.conclude(), null);
    }

    private void retry(SimulationTask task, SimulationProblem problem, String error, Throwable cause) {
        // When this service stops, its threads are interrupted. This still has to be stored.
        boolean interrupted = Thread.interrupted();
        boolean begun = task.status() != SimulationStatus.CREATED && task.status() != SimulationStatus.PREPARING;
        // An error that nobody expected is probably not going away.
        Duration limit = begun && problem != SimulationProblem.UNEXPECTED_ERROR ? simulations.timeout()
                : simulations.preparationTimeout();
        if (Instant.now().isAfter(task.createdAt().plus(limit))) {
            finish(task, SimulationStatus.INCONCLUSIVE, problem);
        }
        else {
            tasks.continueLater(task, simulations.retryDelay(), null, error);
        }
        log.atWarn()
                .addKeyValue("simulationId", task.id())
                .addKeyValue("attempt", task.attempt())
                .addKeyValue("reason", error)
                .setCause(cause)
                .log("Simulation was interrupted");
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void finish(SimulationTask task, SimulationStatus result, SimulationProblem problem) {
        if (tasks.finish(task, result, problem)) {
            metrics.finished(catalog.get(task.scenario()).definition(), task, result);
            log.atInfo()
                    .addKeyValue("simulationId", task.id())
                    .addKeyValue("scenario", task.scenario())
                    .addKeyValue("result", result)
                    .addKeyValue("durationMs", Duration.between(task.createdAt(), Instant.now()).toMillis())
                    .log("Simulation finished");
        }
    }
}
