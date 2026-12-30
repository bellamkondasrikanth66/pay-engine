package com.payengine.fraud.rule;

import com.payengine.fraud.rule.FraudRuleConfiguration.AmountThreshold;

import org.springframework.stereotype.Component;

/** Compares like the rule for high amounts. What sets it apart is that its versions block. */
@Component
class HardTransactionLimitRule implements FraudRule<AmountThreshold> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.HARD_TRANSACTION_LIMIT;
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
