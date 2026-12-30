package com.payengine.payment.money;

import java.math.BigDecimal;

import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.exception.PaymentException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void treatsNumericallyEqualAmountsAsEqual() {
        assertThat(money("10")).isEqualTo(money("10.00")).isEqualTo(money("1E+1")).isEqualTo(money("10.000"));
        assertThat(money("1E+1").amount()).hasToString("10.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-0.01", "-100", "0.001", "10.005", "1E-1000000000",
            "100000000000000000.00", "1E+1000000000"})
    void rejectsAmountsThatCannotBePaid(String amount) {
        assertThatThrownBy(() -> money(amount)).isInstanceOfSatisfying(PaymentException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    @Test
    void acceptsTheSmallestAndLargestAmounts() {
        assertThat(money("0.01").amount()).hasToString("0.01");
        assertThat(money("99999999999999999.99").amount()).hasToString("99999999999999999.99");
    }

    private static Money money(String amount) {
        return Money.ofPayment(new BigDecimal(amount));
    }
}
