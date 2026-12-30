package com.payengine.fraud.rule;

import java.util.List;

/** The real rules without Spring. */
public final class TestRules {

    private TestRules() {
    }

    public static FraudRuleEngine engine() {
        return new FraudRuleEngine(List.of(new HighTransactionAmountRule(), new HardTransactionLimitRule(),
                new PaymentVelocityRule(), new RollingVolumeRule(), new MultipleBeneficiariesRule(),
                new RepeatedFailuresRule()));
    }
}
