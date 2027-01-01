package com.payengine.payment.payment;

import java.math.BigDecimal;

import com.payengine.payment.money.Money;
import com.payengine.workspace.access.DemoLimitException;
import com.payengine.workspace.access.DemoLimits;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** What a visitor of the demo can do in one workspace. The payments that it starts with do not count. */
@ConfigurationProperties("payengine.demo")
public record DemoPaymentLimits(int maxPayments, BigDecimal maxPaymentAmount) {

    static final String ACTIVITY = "PAYMENT";

    static final String DESCRIPTION = "new payments";

    void check(Money amount) {
        if (DemoLimits.apply() && amount.amount().compareTo(maxPaymentAmount) > 0) {
            throw new DemoLimitException(DemoLimitException.REACHED,
                    "A payment in the demo can be at most $%,.2f.".formatted(maxPaymentAmount));
        }
    }
}
