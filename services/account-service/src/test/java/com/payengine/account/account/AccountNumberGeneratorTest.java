package com.payengine.account.account;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountNumberGeneratorTest {

    private final AccountNumberGenerator generator = new AccountNumberGenerator();

    @Test
    void generatesDistinctNumbersInTheExpectedFormat() {
        assertThat(Stream.generate(generator::generate).limit(1_000))
                .allMatch(number -> number.matches("PE[0-9]{12}"))
                .doesNotHaveDuplicates();
    }
}
