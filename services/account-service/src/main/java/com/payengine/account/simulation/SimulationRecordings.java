package com.payengine.account.simulation;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.json.JsonMapper;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The recorded demonstrations. They are files of the application, and nobody can change them at run time. */
@Component
class SimulationRecordings {

    private final Map<String, RecordedSimulation> recordings = new HashMap<>();

    SimulationRecordings(SimulationCatalog catalog, JsonMapper json) throws IOException {
        for (SimulationDefinition definition : catalog.definitions()) {
            ClassPathResource file = new ClassPathResource("simulation-recordings/" + definition.id() + ".json");
            if (!file.exists()) {
                continue;
            }
            try (InputStream content = file.getInputStream()) {
                RecordedSimulation recording = json.readValue(content, RecordedSimulation.class);
                if (!recording.run().scenarioId().equals(definition.id())) {
                    throw new IllegalStateException(file + " belongs to another scenario");
                }
                recordings.put(definition.id(), recording);
            }
        }
    }

    Optional<RecordedSimulation> find(String scenario) {
        return Optional.ofNullable(recordings.get(scenario));
    }
}
