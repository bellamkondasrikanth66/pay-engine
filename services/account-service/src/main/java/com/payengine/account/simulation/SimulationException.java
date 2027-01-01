package com.payengine.account.simulation;

import org.springframework.http.HttpStatus;

/** A request about a simulation that cannot be fulfilled. The message can be shown to the visitor. */
public class SimulationException extends RuntimeException {

    private final HttpStatus status;

    private final String code;

    private SimulationException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static SimulationException unknownScenario() {
        return new SimulationException(HttpStatus.NOT_FOUND, "SIMULATION_NOT_FOUND", "There is no such simulation.");
    }

    static SimulationException unknownRun() {
        return new SimulationException(HttpStatus.NOT_FOUND, "SIMULATION_RUN_NOT_FOUND",
                "There is no such simulation run.");
    }

    static SimulationException noRecording() {
        return new SimulationException(HttpStatus.NOT_FOUND, "RECORDING_NOT_FOUND",
                "There is no recorded demonstration of this simulation.");
    }

    static SimulationException onlyInDemo() {
        return new SimulationException(HttpStatus.CONFLICT, "SIMULATION_NOT_ALLOWED",
                "Simulations run only in a temporary demo workspace.");
    }

    static SimulationException unavailable(String reason) {
        return new SimulationException(HttpStatus.CONFLICT, "SIMULATION_UNAVAILABLE", reason);
    }

    static SimulationException alreadyRunning() {
        return new SimulationException(HttpStatus.CONFLICT, "SIMULATION_RUNNING",
                "Another simulation is still running in this workspace. Wait until it has finished.");
    }

    static SimulationException keyReused() {
        return new SimulationException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                "This idempotency key was used for another simulation.");
    }

    static SimulationException notEnoughPayments(int needed, int left) {
        return new SimulationException(HttpStatus.CONFLICT, "DEMO_LIMIT_REACHED",
                "This simulation needs %d of your demo payments, and %d are left. Reset the demo to start again."
                        .formatted(needed, Math.max(left, 0)));
    }

    static SimulationException capacityReached() {
        return new SimulationException(HttpStatus.SERVICE_UNAVAILABLE, "SIMULATION_CAPACITY_REACHED",
                "Other visitors are running simulations right now. Please try again in a few seconds.");
    }

    static SimulationException serviceUnavailable() {
        return new SimulationException(HttpStatus.SERVICE_UNAVAILABLE, "SIMULATION_SERVICE_UNAVAILABLE",
                "A service that the simulation needs is not available. Nothing was started.");
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
