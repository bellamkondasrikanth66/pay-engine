package com.payengine.account.simulation;

import java.util.Set;

/** The states of a run. The last three are final. */
public enum SimulationStatus {
    /** Stored, and not started yet. */
    CREATED,
    /** Accounts are opened and get their virtual balance. */
    PREPARING,
    /** Payments and refunds are sent. */
    RUNNING,
    /** All requests have an outcome, which is compared with the records of the services. */
    VERIFYING,
    /** Waits for something that PayEngine does by itself, such as the recovery of a payment. */
    PENDING_RECOVERY,
    /** Every expectation was confirmed. */
    PASSED,
    /** An expectation was contradicted. */
    FAILED,
    /** Nothing was contradicted, but the result could not be proved. */
    INCONCLUSIVE;

    Set<SimulationStatus> next() {
        return switch (this) {
            case CREATED -> Set.of(PREPARING, INCONCLUSIVE);
            case PREPARING -> Set.of(RUNNING, INCONCLUSIVE);
            case RUNNING -> Set.of(VERIFYING, PENDING_RECOVERY, INCONCLUSIVE);
            case PENDING_RECOVERY -> Set.of(RUNNING, INCONCLUSIVE);
            case VERIFYING -> Set.of(PASSED, FAILED, INCONCLUSIVE);
            case PASSED, FAILED, INCONCLUSIVE -> Set.of();
        };
    }

    boolean isFinal() {
        return next().isEmpty();
    }
}
