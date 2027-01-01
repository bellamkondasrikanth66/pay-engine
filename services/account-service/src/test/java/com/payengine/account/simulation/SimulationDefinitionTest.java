package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import com.payengine.account.simulation.SimulationDefinition.Category;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class SimulationDefinitionTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "Duplicate", "a--b", "a/b", "-a", "a1"})
    void refusesInvalidIds(String id) {
        assertThatIllegalArgumentException().isThrownBy(() -> define(id, ExecutionType.LIVE, 1, BigDecimal.ONE));
    }

    @Test
    void refusesMorePaymentsThanTheLimit() {
        assertThatIllegalArgumentException().isThrownBy(() -> define("a", ExecutionType.LIVE, 6, BigDecimal.ONE));
        assertThatIllegalArgumentException().isThrownBy(() -> define("a", ExecutionType.LIVE, 1, BigDecimal.ZERO));
        assertThat(define("a", ExecutionType.LIVE, 5, BigDecimal.ONE).payments()).isEqualTo(5);
    }

    @Test
    void nothingThatIsExecutedCanCallItselfRecorded() {
        assertThatIllegalArgumentException().isThrownBy(() -> define("a", ExecutionType.RECORDED, 1, BigDecimal.ONE));
    }

    @Test
    void idsAreUnique() {
        Simulation simulation = new Simulation() {

            @Override
            public SimulationDefinition definition() {
                return define("a", ExecutionType.LIVE, 1, BigDecimal.ONE);
            }

            @Override
            public void run(Execution run) {
            }
        };
        assertThatIllegalStateException().isThrownBy(() -> new SimulationCatalog(List.of(simulation, simulation)));
    }

    /** The results are final, and only a verified run can pass or fail. */
    @ParameterizedTest
    @EnumSource
    void statusesChangeInOneDirection(SimulationStatus status) {
        boolean isResult = List.of(SimulationStatus.PASSED, SimulationStatus.FAILED, SimulationStatus.INCONCLUSIVE)
                .contains(status);
        assertThat(status.isFinal()).isEqualTo(isResult);
        assertThat(status.next().contains(SimulationStatus.INCONCLUSIVE)).isEqualTo(!isResult);
        assertThat(status.next().contains(SimulationStatus.PASSED)).isEqualTo(status == SimulationStatus.VERIFYING);
        assertThat(status.next().contains(SimulationStatus.FAILED)).isEqualTo(status == SimulationStatus.VERIFYING);
    }

    private static SimulationDefinition define(String id, ExecutionType type, int payments, BigDecimal amount) {
        return new SimulationDefinition(id, "Title", "Description", Category.CONCURRENCY, "Concept", type,
                List.of("Ledger Service"), BigDecimal.TEN, amount, 1, payments, List.of("Something happens"),
                Duration.ofSeconds(1));
    }
}
