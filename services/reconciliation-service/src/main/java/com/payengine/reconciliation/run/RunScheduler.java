package com.payengine.reconciliation.run;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Can be switched off, for example in tests that decide themselves when a run proceeds. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("payengine.runs.enabled")
@EnableScheduling
class RunScheduler {

    private final RunPlanner planner;

    private final RunWorker worker;

    RunScheduler(RunPlanner planner, RunWorker worker) {
        this.planner = planner;
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${payengine.runs.poll-interval}")
    void work() {
        planner.requestDueRuns();
        worker.work();
    }
}
