package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Everything a rule may use for its decision. It contains no clock and no database, so the
 * same context always leads to the same result.
 *
 * @param amount of the payment being assessed
 */
public record FraudEvaluationContext(BigDecimal amount, Map<ActivityQuery, BigDecimal> activity) {

    public FraudEvaluationContext {
        activity = Map.copyOf(activity);
    }

    BigDecimal valueOf(ActivityQuery query) {
        BigDecimal value = activity.get(query);
        if (value == null) {
            throw new IllegalStateException("The rule did not declare that it needs " + query);
        }
        return value;
    }
}
