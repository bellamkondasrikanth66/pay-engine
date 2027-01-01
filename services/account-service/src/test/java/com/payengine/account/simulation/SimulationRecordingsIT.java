package com.payengine.account.simulation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.payengine.account.simulation.SimulationTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import static org.assertj.core.api.Assertions.assertThat;

/** A recording must never pass for something that happened in the workspace of a visitor. */
@SimulationTest
class SimulationRecordingsIT {

    private static final String RECORDING = "/api/v1/simulations/{id}/recording";

    @Autowired
    private SimulationTestClient lab;

    @Autowired
    private FakeServices services;

    private UUID visitor;

    @BeforeEach
    void launch() {
        visitor = lab.newVisitor();
    }

    @Test
    void onlyControlledFailuresHaveRecordings() throws IOException {
        Response catalog = lab.read(visitor, "/api/v1/simulations").assertStatus(200);
        List<String> recorded = catalog.get("$.simulations[?(@.hasRecording == true)].id");
        List<String> failures = catalog.get("$.simulations[?(@.executionType == 'CONTROLLED_FAILURE')].id");
        Resource[] files = new PathMatchingResourcePatternResolver()
                .getResources("classpath:simulation-recordings/*");

        assertThat(recorded).isNotEmpty().containsExactlyElementsOf(failures);
        assertThat(files).extracting(Resource::getFilename)
                .containsExactlyInAnyOrderElementsOf(recorded.stream().map(id -> id + ".json").toList());
        lab.read(visitor, RECORDING, "duplicate-payment").assertProblem(404, "RECORDING_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"lost-response", "service-outage", "delayed-notification"})
    void sayWhereTheyComeFrom(String scenario) {
        Response recording = lab.read(visitor, RECORDING, scenario).assertStatus(200);

        assertThat(recording.<String>get("$.version")).matches("\\d+\\.\\d+\\.\\d+");
        assertThat(recording.<String>get("$.commit")).matches("[0-9a-f]{7,40}");
        assertThat(recording.<String>get("$.environment")).contains("test environment");
        assertThat(recording.<String>get("$.run.executionType")).isEqualTo("RECORDED");
        assertThat(recording.<String>get("$.run.scenarioId")).isEqualTo(scenario);
        assertThat(recording.<Object>get("$.run.id")).isNull();
        LocalDate day = Instant.parse(recording.get("$.run.createdAt")).atZone(ZoneOffset.UTC).toLocalDate();
        assertThat(recording.<String>get("$.capturedOn")).isEqualTo(day.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"lost-response", "service-outage", "delayed-notification"})
    void readingARecordingRunsNothing(String scenario) {
        lab.read(visitor, RECORDING, scenario).assertStatus(200);

        assertThat(lab.read(visitor, "/api/v1/simulation-runs").<Integer>get("$.totalElements")).isZero();
        assertThat(lab.read(visitor, "/api/v1/simulations").<Integer>get("$.usedRuns")).isZero();
        assertThat(services.payments(visitor)).isZero();
    }

    /** If a scenario changes, its recording has to be captured again. */
    @ParameterizedTest
    @ValueSource(strings = {"lost-response", "service-outage", "delayed-notification"})
    void showWhatARunShowsToday(String scenario) {
        Response recording = lab.read(visitor, RECORDING, scenario).assertStatus(200);
        Response run = lab.complete(visitor, scenario).assertResult("PASSED");

        for (String facts : List.of("title", "expected", "outcome")) {
            assertThat(recording.<List<String>>get("$.run.evidence.expectations[*]." + facts))
                    .isEqualTo(run.<List<String>>get("$.evidence.expectations[*]." + facts));
        }
        assertThat(recording.<String>get("$.run.title")).isEqualTo(run.get("$.title"));
        assertThat(recording.<List<Double>>get("$.run.evidence.balances[*].source")).isEqualTo(run.sourceBalances());
    }

    @ParameterizedTest
    @ValueSource(strings = {"lost-response", "service-outage", "delayed-notification"})
    void containNothingAboutTheMachine(String scenario) throws IOException {
        String file = new ClassPathResource("simulation-recordings/" + scenario + ".json")
                .getContentAsString(StandardCharsets.UTF_8).toLowerCase();

        assertThat(Arrays.asList("localhost", "127.0.0.1", "/users/", "/home/", "http:", "@", "password", "secret",
                "token", "exception", "select ")).noneMatch(file::contains);
    }
}
