package com.payengine.ledger.money;

import java.math.BigDecimal;

import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    private static Money money(String amount) {
        return new Money(new BigDecimal(amount));
    }

    @Test
    void treatsNumericallyEqualAmountsAsEqual() {
        assertThat(money("10")).isEqualTo(money("10.00")).isEqualTo(money("1E+1")).isEqualTo(money("10.000"))
                .hasSameHashCodeAs(money("10.00"));
        assertThat(money("1E+1").amount()).hasToString("10.00");
        assertThat(money("0E-1000000000")).isEqualTo(Money.ZERO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-0.01", "-100", "0.001", "10.005", "1E-1000000000",
            "100000000000000000.00", "1E+1000000000"})
    void rejectsAmountsThatCannotBePosted(String amount) {
        assertThatThrownBy(() -> Money.ofPosting(new BigDecimal(amount)))
                .isInstanceOfSatisfying(LedgerException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    @Test
    void acceptsTheSmallestAndLargestAmounts() {
        assertThat(Money.ofPosting(new BigDecimal("0.01")).amount()).hasToString("0.01");
        assertThat(Money.ofPosting(new BigDecimal("99999999999999999.99"))).isEqualTo(Money.MAX);
    }

    @Test
    void addsAndSubtractsExactly() {
        assertThat(money("0.10").plus(money("0.20"))).isEqualTo(money("0.30"));
        assertThat(money("0.30").minus(money("0.30"))).isEqualTo(Money.ZERO);
    }

    @Test
    void rejectsResultsOutsideTheSupportedRange() {
        assertThatThrownBy(() -> Money.MAX.plus(money("0.01")))
                .isInstanceOfSatisfying(LedgerException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BALANCE_LIMIT_EXCEEDED));
        assertThatThrownBy(() -> money("1.00").minus(money("1.01")))
                .isInstanceOfSatisfying(LedgerException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
    }
}
