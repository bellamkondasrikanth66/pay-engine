package com.payengine.account.simulation;

/** Why a run ended without a proof. The texts are for the visitor and contain no internal details. */
enum SimulationProblem {
    TIMED_OUT("The result could not be confirmed in time. PayEngine still finishes every payment that has begun."),
    SERVICE_UNAVAILABLE("A service that the simulation needs did not answer, so the result could not be verified."),
    WORKSPACE_ENDED("The demo workspace ended during the simulation. Payments that had begun are still finished."),
    PAYMENT_LIMIT_REACHED("The demo workspace does not have enough payments left for this simulation."),
    UNEXPECTED_ERROR("The simulation stopped because of an unexpected error.");

    private final String message;

    SimulationProblem(String message) {
        this.message = message;
    }

    String message() {
        return message;
    }
}
