package com.payengine.account.simulation;

/**
 * A scenario that can be executed. It runs from the beginning every time a worker takes it over, so
 * everything that changes something has to go through {@link Execution#once}.
 */
interface Simulation {

    SimulationDefinition definition();

    void run(Execution run);
}
