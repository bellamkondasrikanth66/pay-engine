package com.payengine.account.simulation;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Looks for due runs and executes a limited number of them at once. A slow one occupies one of the
 * places, and the others continue. It also works when new simulations are switched off.
 */
@Component
@EnableScheduling
@ConditionalOnProperty("payengine.demo.enabled")
class SimulationScheduler {

    private static final Logger log = LoggerFactory.getLogger(SimulationScheduler.class);

    private final SimulationTasks tasks;

    private final SimulationWorker worker;

    private final Semaphore places;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    SimulationScheduler(SimulationTasks tasks, SimulationWorker worker, SimulationProperties simulations) {
        this.tasks = tasks;
        this.worker = worker;
        this.places = new Semaphore(simulations.maxRunning());
    }

    @Scheduled(fixedDelayString = "${payengine.simulations.poll-interval}")
    void startDueRuns() {
        while (places.tryAcquire()) {
            boolean started = false;
            try {
                started = tasks.claimNext().map(task -> {
                    threads.execute(() -> execute(task));
                    return true;
                }).orElse(false);
            }
            finally {
                if (!started) {
                    places.release();
                }
            }
            if (!started) {
                return;
            }
        }
    }

    private void execute(SimulationTask task) {
        try {
            worker.execute(task);
        }
        catch (RuntimeException ex) {
            // For example, the database is gone. The run is due again when its lease ends.
            log.atError().addKeyValue("simulationId", task.id()).setCause(ex).log("A simulation was abandoned");
        }
        finally {
            places.release();
        }
    }

    /** Runs are continued after the restart. They only get a moment to give up their lease. */
    @PreDestroy
    void stop() throws InterruptedException {
        threads.shutdownNow();
        threads.awaitTermination(2, TimeUnit.SECONDS);
    }
}
