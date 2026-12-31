package com.payengine.reconciliation.run;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;

import org.springframework.stereotype.Component;

/** Requests the regular runs of every active workspace. Any number of instances may do so, and only one succeeds. */
@Component
class RunPlanner {

    private final RunStore store;

    private final Workspaces workspaces;

    private final RunProperties properties;

    private final Clock clock;

    RunPlanner(RunStore store, Workspaces workspaces, RunProperties properties, Clock clock) {
        this.store = store;
        this.workspaces = workspaces;
        this.properties = properties;
        this.clock = clock;
    }

    void requestDueRuns() {
        for (UUID workspace : workspaces.findActive(properties.minimumWorkspaceAge())) {
            try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
                request(RunType.FULL, properties.fullInterval());
                request(RunType.INCREMENTAL, properties.incrementalInterval());
            }
        }
    }

    private void request(RunType type, Duration interval) {
        if (interval.isPositive()) {
            store.create(type, null, clock.instant().minus(interval));
        }
    }
}
