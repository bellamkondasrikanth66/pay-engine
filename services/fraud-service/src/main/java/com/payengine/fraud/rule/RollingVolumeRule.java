package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Optional;

import com.payengine.fraud.rule.ActivityQuery.Metric;
import com.payengine.fraud.rule.FraudRuleConfiguration.VolumeLimit;

import org.springframework.stereotype.Component;

/**
 * Adds up what the account tried to send, including the current payment. Blocked and held
 * payments count as well, so this is not the volume that was settled. The maximum itself is
 * still allowed.
 */
@Component
class RollingVolumeRule implements FraudRule<VolumeLimit> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.HIGH_ROLLING_VOLUME;
    }

    @Override
    public Class<VolumeLimit> configurationType() {
        return VolumeLimit.class;
    }

    @Override
    public Optional<ActivityQuery> requiredActivity(VolumeLimit configuration) {
        return Optional.of(query(configuration));
    }

    @Override
    public Finding evaluate(VolumeLimit configuration, FraudEvaluationContext context) {
        BigDecimal volume = context.valueOf(query(configuration)).add(context.amount());
        BigDecimal maximum = configuration.maximumVolume();
        return new Finding(volume.compareTo(maximum) > 0, volume, maximum,
                "The account attempted to send " + AmountComparison.dollars(volume) + " of at most "
                        + AmountComparison.dollars(maximum) + " within "
                        + configuration.windowSeconds() + " seconds.");
    }

    private static ActivityQuery query(VolumeLimit configuration) {
        return new ActivityQuery(Metric.ATTEMPTED_VOLUME, configuration.window());
    }
}
