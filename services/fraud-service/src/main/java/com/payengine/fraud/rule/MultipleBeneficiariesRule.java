package com.payengine.fraud.rule;

import java.math.BigDecimal;
import java.util.Optional;

import com.payengine.fraud.rule.ActivityQuery.Metric;
import com.payengine.fraud.rule.FraudRuleConfiguration.BeneficiaryLimit;

import org.springframework.stereotype.Component;

/** Counts different recipients, including the current one. The maximum itself is still allowed. */
@Component
class MultipleBeneficiariesRule implements FraudRule<BeneficiaryLimit> {

    @Override
    public FraudRuleType type() {
        return FraudRuleType.MULTIPLE_BENEFICIARIES;
    }

    @Override
    public Class<BeneficiaryLimit> configurationType() {
        return BeneficiaryLimit.class;
    }

    @Override
    public Optional<ActivityQuery> requiredActivity(BeneficiaryLimit configuration) {
        return Optional.of(query(configuration));
    }

    @Override
    public Finding evaluate(BeneficiaryLimit configuration, FraudEvaluationContext context) {
        BigDecimal beneficiaries = context.valueOf(query(configuration)).add(BigDecimal.ONE);
        BigDecimal maximum = BigDecimal.valueOf(configuration.maximumBeneficiaries());
        return new Finding(beneficiaries.compareTo(maximum) > 0, beneficiaries, maximum,
                "The account paid " + beneficiaries + " of at most " + maximum + " different recipients within "
                        + configuration.windowSeconds() + " seconds.");
    }

    private static ActivityQuery query(BeneficiaryLimit configuration) {
        return new ActivityQuery(Metric.OTHER_BENEFICIARIES, configuration.window());
    }
}
