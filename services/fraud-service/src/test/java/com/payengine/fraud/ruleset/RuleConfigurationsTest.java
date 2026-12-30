package com.payengine.fraud.ruleset;

import java.math.BigDecimal;

import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;
import com.payengine.fraud.rule.FraudRuleConfiguration.AmountThreshold;
import com.payengine.fraud.rule.FraudRuleConfiguration.AttemptLimit;
import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.rule.TestRules;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuleConfigurationsTest {

    private final RuleConfigurations configurations = new RuleConfigurations(TestRules.engine(),
            Validation.buildDefaultValidatorFactory().getValidator());

    @Test
    void readsTheFieldsOfTheRule() {
        assertThat(configurations.parse(FraudRuleType.HIGH_TRANSACTION_AMOUNT, "{\"minimumAmount\": 0.10}"))
                .isEqualTo(new AmountThreshold(new BigDecimal("0.10")));
        assertThat(configurations.parse(FraudRuleType.EXCESSIVE_PAYMENT_VELOCITY,
                "{\"windowSeconds\": 60, \"maximumAttempts\": 5}")).isEqualTo(new AttemptLimit(5, 60));
    }

    @Test
    void writesWhatItReads() {
        AmountThreshold threshold = new AmountThreshold(new BigDecimal("12345678901234567.89"));

        String json = configurations.toJson(threshold);

        assertThat(configurations.parse(FraudRuleType.HARD_TRANSACTION_LIMIT, json)).isEqualTo(threshold);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "HIGH_TRANSACTION_AMOUNT    | {}                                             | minimumAmount must not be null",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": 0}                         | minimumAmount must be",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": -5}                        | minimumAmount must be",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": 0.001}                     | minimumAmount",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": 1e999999999}               | minimumAmount",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": \"5000\"}                  | minimumAmount is not supported",
            "HIGH_TRANSACTION_AMOUNT    | {\"minimumAmount\": 5, \"formula\": \"a > b\"} | formula is not supported",
            "HIGH_TRANSACTION_AMOUNT    | {\"maximumAttempts\": 5, \"windowSeconds\": 5} | is not supported",
            "HIGH_TRANSACTION_AMOUNT    | []                                             | must be an object",
            "HIGH_TRANSACTION_AMOUNT    | null                                           | must be an object",
            "EXCESSIVE_PAYMENT_VELOCITY | {\"maximumAttempts\": 0, \"windowSeconds\": 60}     | maximumAttempts must be",
            "EXCESSIVE_PAYMENT_VELOCITY | {\"maximumAttempts\": 5.5, \"windowSeconds\": 60}   | maximumAttempts is not supported",
            "EXCESSIVE_PAYMENT_VELOCITY | {\"maximumAttempts\": 5, \"windowSeconds\": 0}      | windowSeconds must be",
            "EXCESSIVE_PAYMENT_VELOCITY | {\"maximumAttempts\": 5, \"windowSeconds\": 604801} | windowSeconds must be",
            "HIGH_ROLLING_VOLUME        | {\"maximumVolume\": 100.00}                         | windowSeconds must not be null",
            "MULTIPLE_BENEFICIARIES     | {\"windowSeconds\": 60}                             | maximumBeneficiaries must not",
            "REPEATED_PAYMENT_FAILURES  | {\"minimumFailures\": 0, \"windowSeconds\": 60}     | minimumFailures must be"
    })
    void refusesAnythingElse(FraudRuleType type, String json, String problem) {
        assertThatThrownBy(() -> configurations.parse(type, json))
                .isInstanceOfSatisfying(FraudException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_RULE_CONFIGURATION))
                .hasMessageStartingWith("The configuration of " + type + " is invalid: ")
                .hasMessageContaining(problem);
    }
}
