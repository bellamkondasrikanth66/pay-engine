package com.payengine.account.demo;

import java.util.Optional;
import java.util.UUID;

import com.payengine.account.correlation.CorrelationId;
import com.payengine.account.demo.ServiceCalls.Service;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Ends expired workspaces, tells the other services, and later has every service remove its own
 * records. A service refuses that while it still has unfinished work, and is then asked again.
 */
@Component
class DemoCleaner {

    private static final Logger log = LoggerFactory.getLogger(DemoCleaner.class);

    private final DemoWorkspaces registry;

    private final DemoTasks tasks;

    private final DemoServices services;

    private final Workspaces workspaces;

    private final DemoLabs labs;

    private final DemoProperties demo;

    private final DemoMetrics metrics;

    private final Spans spans;

    DemoCleaner(DemoWorkspaces registry, DemoTasks tasks, DemoServices services, Workspaces workspaces,
            DemoLabs labs, DemoProperties demo, DemoMetrics metrics, Spans spans) {
        this.registry = registry;
        this.tasks = tasks;
        this.services = services;
        this.workspaces = workspaces;
        this.labs = labs;
        this.demo = demo;
        this.metrics = metrics;
        this.spans = spans;
    }

    void cleanUp() {
        registry.retireExpired();
        Optional<DemoTask> task = tasks.claimRemoval();
        while (task.isPresent()) {
            carryOut(task.get());
            task = tasks.claimRemoval();
        }
    }

    private void carryOut(DemoTask task) {
        try (CorrelationId.Scope scope = CorrelationId.use(task.workspaceId().toString());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(task.workspaceId());
                Spans.Scope span = spans.root("workspace.clean-up")) {
            try {
                Optional<UUID> lab = labs.find();
                lab.ifPresent(this::retire);
                retire(task.workspaceId());
                if (!task.announced()) {
                    tasks.announced(task);
                }
                else {
                    // The lab first, because afterwards nobody would know that it exists.
                    lab.ifPresent(this::purge);
                    purge(task.workspaceId());
                    tasks.removed(task);
                    metrics.removed();
                    log.atInfo().addKeyValue("workspaceId", task.workspaceId()).log("Demo workspace removed");
                }
            }
            catch (DemoStepException ex) {
                postpone(task, ex.code(), ex.getCause());
            }
            catch (RuntimeException ex) {
                postpone(task, "UNEXPECTED_ERROR", ex);
            }
        }
    }

    /**
     * Also done right before the removal, because a preparation that was under way when the visitor
     * left may have registered the workspace after the first time.
     */
    private void retire(UUID workspace) {
        workspaces.retire(workspace);
        for (Service service : Service.values()) {
            services.retire(service, workspace);
        }
    }

    private void purge(UUID workspace) {
        for (Service service : Service.values()) {
            if (!services.purge(service, workspace)) {
                throw new DemoStepException(service + "_HAS_UNFINISHED_WORK");
            }
        }
        if (!workspaces.purge(workspace)) {
            throw new DemoStepException("ACCOUNT_HAS_UNFINISHED_WORK");
        }
    }

    private void postpone(DemoTask task, String error, Throwable cause) {
        tasks.removeAgain(task, demo.cleanupRetryDelay(), error);
        metrics.removalPostponed();
        log.atWarn()
                .addKeyValue("workspaceId", task.workspaceId())
                .addKeyValue("reason", error)
                .setCause(cause)
                .log("Demo workspace could not be cleaned up and will be tried again");
    }
}
