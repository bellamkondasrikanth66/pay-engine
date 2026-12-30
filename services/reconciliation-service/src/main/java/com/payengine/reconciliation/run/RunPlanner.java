package com.payengine.reconciliation.run;

import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Component;

/** Requests the regular runs. Any number of instances may do so, and only one succeeds. */
@Component
class RunPlanner {

    private final RunStore store;

    private final RunProperties properties;

    private final Clock clock;

    RunPlanner(RunStore store, RunProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    void requestDueRuns() {
        request(RunType.FULL, properties.fullInterval());
        request(RunType.INCREMENTAL, properties.incrementalInterval());
    }

    private void request(RunType type, Duration interval) {
        if (interval.isPositive()) {
            store.create(type, null, clock.instant().minus(interval));
        }
    }
}
