package com.payengine.payment.idempotency;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequestFingerprintTest {

    @Test
    void isTheSameForTheSameValues() {
        assertThat(RequestFingerprint.of("a", null, 1)).isEqualTo(RequestFingerprint.of("a", null, 1))
                .matches("[0-9a-f]{64}");
    }

    @Test
    void separatesValuesThatWouldOtherwiseRunTogether() {
        assertThat(RequestFingerprint.of("a;1:b")).isNotEqualTo(RequestFingerprint.of("a", "b"));
        assertThat(RequestFingerprint.of("ab", "c")).isNotEqualTo(RequestFingerprint.of("a", "bc"));
        assertThat(RequestFingerprint.of("-")).isNotEqualTo(RequestFingerprint.of((Object) null));
    }
}
