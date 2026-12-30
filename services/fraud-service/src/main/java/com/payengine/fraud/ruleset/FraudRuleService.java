package com.payengine.fraud.ruleset;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;
import com.payengine.fraud.rule.RuleSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FraudRuleService {

    private static final Logger log = LoggerFactory.getLogger(FraudRuleService.class);

    private final FraudRuleRepository rules;

    private final RuleConfigurations configurations;

    private final Clock clock;

    FraudRuleService(FraudRuleRepository rules, RuleConfigurations configurations, Clock clock) {
        this.rules = rules;
        this.configurations = configurations;
        this.clock = clock;
    }

    /** Not cached, so a change applies to the next assessment on every instance. */
    @Transactional(readOnly = true)
    public RuleSet activeRules() {
        return rules.findActive();
    }

    @Transactional(readOnly = true)
    public List<RuleResponse> getAll() {
        return rules.findAll();
    }

    @Transactional(readOnly = true)
    public RuleDetails get(UUID id) {
        RuleResponse rule = find(id);
        return new RuleDetails(rule, rules.findVersions(rule));
    }

    /**
     * Adds a version and makes it the current one. Earlier versions stay as they are, and so do
     * the assessments that used them.
     */
    @Transactional
    RuleResponse update(UUID id, UpdateRuleRequest request) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // First, because it makes concurrent changes take turns. Only then is the rule read.
        int rulesetVersion = rules.startNextRuleset(now);
        RuleResponse current = find(id);
        if (current.currentVersion() != request.expectedVersion()) {
            throw new FraudException(ErrorCode.RULE_VERSION_CONFLICT, "The rule has version "
                    + current.currentVersion() + " now. Read it again before changing it.");
        }
        int riskPoints = request.riskPoints() == null ? current.riskPoints() : request.riskPoints();
        if (current.hardBlock() && riskPoints != current.riskPoints()) {
            throw new FraudException(ErrorCode.INVALID_RULE_CONFIGURATION,
                    "The points of a rule that always blocks cannot be changed.");
        }
        rules.addVersion(id, new RuleVersion(
                current.currentVersion() + 1,
                rulesetVersion,
                request.enabled() == null ? current.enabled() : request.enabled(),
                riskPoints,
                current.hardBlock(),
                request.configuration() == null || request.configuration().isNull()
                        ? current.configuration()
                        : configurations.parse(current.ruleCode(), request.configuration()),
                request.changeReason().strip(),
                now));
        log.atInfo().addKeyValue("rule", current.ruleCode()).addKeyValue("version", current.currentVersion() + 1)
                .addKeyValue("rulesetVersion", rulesetVersion).log("Fraud rule changed");
        return find(id);
    }

    private RuleResponse find(UUID id) {
        return rules.find(id).orElseThrow(
                () -> new FraudException(ErrorCode.RULE_NOT_FOUND, "Rule " + id + " was not found."));
    }
}
