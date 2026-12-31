package com.payengine.account.wallet;

import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class WalletProvisioningPropertiesTest {

    private static final WalletProvisioningProperties PROVISIONING = new WalletProvisioningProperties(true,
            Duration.ofSeconds(1), 20, Duration.ofSeconds(2), Duration.ofMinutes(5), Duration.ofSeconds(30));

    @ParameterizedTest
    @CsvSource({
            "1, 0.0, 1000",
            "1, 1.0, 2000",
            "2, 1.0, 4000",
            "5, 1.0, 32000",
            "9, 1.0, 300000",
            "2147483647, 0.0, 150000",
            "2147483647, 1.0, 300000"
    })
    void delayDoublesUpToTheMaximum(int attempt, double random, long expected) {
        assertThat(PROVISIONING.delayAfter(attempt, random)).hasMillis(expected);
    }
}
