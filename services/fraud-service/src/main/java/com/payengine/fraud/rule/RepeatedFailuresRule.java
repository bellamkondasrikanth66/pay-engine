package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Optional;

import com.payengine.fraud.rule.ActivityQuery.Metric;
import com.payengine.fraud.rule.FraudRuleConfiguration.FailureLimit;

import org.springframework.stereotype.Component;

/**
 * Counts earlier payments that were refused for a financial reason. The minimum itself
 * triggers the rule. Outcomes arrive through Kafka, so a very recent one may be missing.
 */
@Component
class RepeatedFailuresRule implements FraudRule<FailureLimit> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.REPEATED_PAYMENT_FAILURES;
    }

    @Override
    public Class<FailureLimit> configurationType() {
        return FailureLimit.class;
    }

    @Override
    public Optional<ActivityQuery> requiredActivity(FailureLimit configuration) {
        return Optional.of(query(configuration));
    }

    @Override
    public Finding evaluate(FailureLimit configuration, FraudEvaluationContext context) {
        BigDecimal failures = context.valueOf(query(configuration));
        BigDecimal minimum = BigDecimal.valueOf(configuration.minimumFailures());
        return new Finding(failures.compareTo(minimum) >= 0, failures, minimum,
                "The account had " + failures + " refused payments, and " + minimum + " are unusual, within "
                        + configuration.windowSeconds() + " seconds.");
    }

    private static ActivityQuery query(FailureLimit configuration) {
        return new ActivityQuery(Metric.QUALIFYING_FAILURES, configuration.window());
    }
}
