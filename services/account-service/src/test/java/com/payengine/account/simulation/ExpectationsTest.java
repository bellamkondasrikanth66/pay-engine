package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.util.List;

import com.payengine.account.simulation.SimulationEvidence.Expectation;
import com.payengine.account.simulation.SimulationEvidence.Outcome;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExpectationsTest {

    private final Expectations expectations = new Expectations();

    @Test
    void passesWhenEverythingIsConfirmed() {
        expectations.count("Transfers", 1, 1L).money("Moved", new BigDecimal("100"), new BigDecimal("100.00"))
                .text("Status", "COMPLETED", "COMPLETED").atLeast("Duplicates", 4, 5)
                .holds("Order", "First", true, "First");

        assertThat(expectations.list()).extracting(Expectation::outcome).containsOnly(Outcome.CONFIRMED);
        assertThat(Expectations.judge(expectations.list())).isEqualTo(SimulationStatus.PASSED);
    }

    @Test
    void oneContradictionIsEnoughToFail() {
        expectations.count("Transfers", 1, 2L).count("Unknown", 1, null).text("Status", "COMPLETED", "COMPLETED");

        assertThat(Expectations.judge(expectations.list())).isEqualTo(SimulationStatus.FAILED);
        assertThat(expectations.list().getFirst()).isEqualTo(
                new Expectation("Transfers", "1", "2", Outcome.CONTRADICTED));
    }

    @Test
    void missingEvidenceIsNeverASuccess() {
        expectations.count("Transfers", 1, 1L).money("Moved", BigDecimal.ONE, null);

        assertThat(Expectations.judge(expectations.list())).isEqualTo(SimulationStatus.INCONCLUSIVE);
        assertThat(expectations.list().getLast().actual()).isEqualTo("Not verified");
        assertThat(Expectations.judge(List.of())).isEqualTo(SimulationStatus.INCONCLUSIVE);
    }

    @Test
    void comparesAmountsExactly() {
        expectations.money("Moved", new BigDecimal("100.00"), new BigDecimal("100.01"));

        assertThat(expectations.list().getFirst().outcome()).isEqualTo(Outcome.CONTRADICTED);
        assertThat(Expectations.format(new BigDecimal("-12345.6"))).isEqualTo("-$12,345.60");
    }
}
