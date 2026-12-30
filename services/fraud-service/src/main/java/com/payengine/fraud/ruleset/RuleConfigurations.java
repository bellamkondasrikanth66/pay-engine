package com.payengine.fraud.ruleset;

import java.util.stream.Collectors;

import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;
import com.payengine.fraud.rule.FraudRuleConfiguration;
import com.payengine.fraud.rule.FraudRuleEngine;
import com.payengine.fraud.rule.FraudRuleType;
import jakarta.validation.Validator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/** Converts between the JSON of a rule version and its typed, validated configuration. */
@Component
class RuleConfigurations {

    // Strict, because a threshold that is ignored or rounded would change decisions silently.
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private final FraudRuleEngine engine;

    private final Validator validator;

    RuleConfigurations(FraudRuleEngine engine, Validator validator) {
        this.engine = engine;
        this.validator = validator;
    }

    FraudRuleConfiguration parse(FraudRuleType type, String value) {
        return parse(type, json.readTree(value));
    }

    /** @throws FraudException if the rule does not accept the configuration */
    FraudRuleConfiguration parse(FraudRuleType type, JsonNode value) {
        FraudRuleConfiguration configuration;
        try {
            configuration = value.isObject() ? json.treeToValue(value, engine.configurationType(type)) : null;
        }
        catch (DatabindException ex) {
            throw invalid(type, ex.getPath().stream()
                    .map(JacksonException.Reference::getPropertyName)
                    .collect(Collectors.joining(".", "", " is not supported or has an invalid value")));
        }
        if (configuration == null) {
            throw invalid(type, "it must be an object");
        }
        String violations = validator.validate(configuration).stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted()
                .collect(Collectors.joining(", "));
        if (!violations.isEmpty()) {
            throw invalid(type, violations);
        }
        return configuration;
    }

    String toJson(FraudRuleConfiguration configuration) {
        return json.writeValueAsString(configuration);
    }

    private static FraudException invalid(FraudRuleType type, String problem) {
        return new FraudException(ErrorCode.INVALID_RULE_CONFIGURATION,
                "The configuration of " + type + " is invalid: " + problem + ".");
    }
}
