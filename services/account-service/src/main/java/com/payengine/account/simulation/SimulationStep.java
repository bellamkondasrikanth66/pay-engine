package com.payengine.account.simulation;

import java.time.Instant;

/**
 * Something that a service has reported, as the timeline shows it.
 *
 * @param source     the service that reported it
 * @param occurredAt the service's own time
 */
record SimulationStep(String title, String detail, String source, Instant occurredAt) {

    static final String LAB = "Simulation Lab";

    /** Something that this service has just done itself. */
    static SimulationStep now(String title, String detail) {
        return new SimulationStep(title, detail, LAB, Instant.now());
    }
}
