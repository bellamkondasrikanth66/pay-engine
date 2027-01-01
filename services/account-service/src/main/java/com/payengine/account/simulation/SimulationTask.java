package com.payengine.account.simulation;

import java.time.Instant;
import java.util.UUID;

/**
 * A run that a worker has taken over.
 *
 * @param workspaceId the visitor's own workspace, which the run belongs to
 * @param waitingFor  what the previous worker waited for, or null
 * @param attempt     tells this worker from an earlier one whose lease has ended
 * @param cause       the span that requested the run, or null if it was not recorded
 */
record SimulationTask(UUID id, UUID workspaceId, String scenario, SimulationStatus status, String waitingFor,
        Instant createdAt, int attempt, String cause) {
}
