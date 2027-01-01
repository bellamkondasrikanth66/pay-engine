package com.payengine.account.simulation;

/** The run cannot be continued. Its result stays unproved, whatever has happened so far. */
class SimulationEndedException extends RuntimeException {

    private final SimulationProblem problem;

    SimulationEndedException(SimulationProblem problem) {
        super(problem.name());
        this.problem = problem;
    }

    SimulationProblem problem() {
        return problem;
    }
}
