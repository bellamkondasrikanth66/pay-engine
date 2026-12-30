package com.payengine.fraud.rule;

import com.payengine.fraud.rule.FraudRuleConfiguration.AmountThreshold;

import org.springframework.stereotype.Component;

@Component
class HighTransactionAmountRule implements FraudRule<AmountThreshold> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.HIGH_TRANSACTION_AMOUNT;
    }

    @Override
    public Class<AmountThreshold> configurationType() {
        return AmountThreshold.class;
    }

    @Override
    public Finding evaluate(AmountThreshold configuration, FraudEvaluationContext context) {
        return AmountComparison.compare(context.amount(), configuration.minimumAmount());
    }
}
