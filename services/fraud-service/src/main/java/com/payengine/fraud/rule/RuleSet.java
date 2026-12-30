package com.payengine.fraud.rule;

import java.util.Comparator;
import java.util.List;

/**
 * The enabled rules at one moment.
 *
 * @param version increases with every change to any rule
 */
public record RuleSet(int version, List<ConfiguredRule> rules) {

    public RuleSet {
        // Results are stored and explained in the same order every time.
        rules = rules.stream().sorted(Comparator.comparing(ConfiguredRule::type)).toList();
    }
}
