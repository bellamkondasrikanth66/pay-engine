package com.payengine.observability;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class MetricsTokenTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";

    @Test
    void onlyTheExactTokenIsAccepted() {
        MetricsToken token = new MetricsToken(TOKEN);

        assertThat(token.isIn("Bearer " + TOKEN)).isTrue();
        assertThat(token.isIn("Basic " + TOKEN)).isFalse();
        assertThat(token.isIn(TOKEN)).isFalse();
        assertThat(token.isIn("Bearer " + TOKEN + "0")).isFalse();
        assertThat(token.isIn(null)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Bearer ", "Bearer", "Bearer null"})
    void withoutATokenNobodyIsAccepted(String header) {
        assertThat(new MetricsToken("").isIn(header)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"change-me", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void aTokenThatCouldBeGuessedStopsTheStart(String weak) {
        assertThatIllegalStateException().isThrownBy(() -> new MetricsToken(weak))
                .withMessageContaining("METRICS_TOKEN").withMessageNotContaining(weak);
    }

    @Test
    void theTokenIsNotPrinted() {
        assertThat(new MetricsToken(TOKEN)).asString().doesNotContain(TOKEN);
    }
}
