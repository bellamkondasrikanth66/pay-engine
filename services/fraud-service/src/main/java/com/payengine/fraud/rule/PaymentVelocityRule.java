package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Optional;

import com.payengine.fraud.rule.ActivityQuery.Metric;
import com.payengine.fraud.rule.FraudRuleConfiguration.AttemptLimit;

import org.springframework.stereotype.Component;

/** Counts payment attempts, including the current one. The maximum itself is still allowed. */
@Component
class PaymentVelocityRule implements FraudRule<AttemptLimit> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.EXCESSIVE_PAYMENT_VELOCITY;
    }

    @Override
    public Class<AttemptLimit> configurationType() {
        return AttemptLimit.class;
    }

    @Override
    public Optional<ActivityQuery> requiredActivity(AttemptLimit configuration) {
        return Optional.of(query(configuration));
    }

    @Override
    public Finding evaluate(AttemptLimit configuration, FraudEvaluationContext context) {
        BigDecimal attempts = context.valueOf(query(configuration)).add(BigDecimal.ONE);
        BigDecimal maximum = BigDecimal.valueOf(configuration.maximumAttempts());
        return new Finding(attempts.compareTo(maximum) > 0, attempts, maximum,
                "The account made " + attempts + " of at most " + maximum + " payment attempts within "
                        + configuration.windowSeconds() + " seconds.");
    }

    private static ActivityQuery query(AttemptLimit configuration) {
        return new ActivityQuery(Metric.ATTEMPTS, configuration.window());
    }
}
