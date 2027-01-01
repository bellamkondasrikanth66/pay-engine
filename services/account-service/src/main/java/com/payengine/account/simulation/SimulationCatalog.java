package com.payengine.account.simulation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

/** All scenarios, in the order of the page. Nothing else can be executed. */
@Component
class SimulationCatalog {

    private final Map<String, Simulation> simulations = new LinkedHashMap<>();

    SimulationCatalog(List<Simulation> all) {
        for (Simulation simulation : all) {
            if (simulations.put(simulation.definition().id(), simulation) != null) {
                throw new IllegalStateException("Two scenarios are called " + simulation.definition().id());
            }
        }
    }

    List<SimulationDefinition> definitions() {
        return simulations.values().stream().map(Simulation::definition).toList();
    }

    Optional<SimulationDefinition> find(String id) {
        return Optional.ofNullable(simulations.get(id)).map(Simulation::definition);
    }

    Simulation get(String id) {
        return Optional.ofNullable(simulations.get(id)).orElseThrow();
    }
}
