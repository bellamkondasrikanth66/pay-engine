package com.payengine.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Counts what a transaction has done once it is committed, and nothing if it is rolled back. */
public final class Committed {

    private static final Logger log = LoggerFactory.getLogger(Committed.class);

    private Committed() {
    }

    /** @param measurement runs at once if there is no transaction */
    public static void count(Runnable measurement) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            measure(measurement);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

            @Override
            public void afterCommit() {
                measure(measurement);
            }
        });
    }

    /** What is committed must not look like a failure because it could not be counted. */
    private static void measure(Runnable measurement) {
        try {
            measurement.run();
        }
        catch (RuntimeException ex) {
            log.atWarn().setCause(ex).log("A measurement failed");
        }
    }
}
