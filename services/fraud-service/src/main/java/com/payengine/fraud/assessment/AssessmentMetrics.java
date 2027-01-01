package com.payengine.fraud.assessment;

import java.util.concurrent.TimeUnit;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.stereotype.Component;

/** Counts since the start of this instance. Labels have few values and never contain IDs or amounts. */
@Component
class AssessmentMetrics {

    private final MeterRegistry registry;

    AssessmentMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Registered at once, so that all of them are visible before the first assessment.
        for (RiskDecision decision : RiskDecision.values()) {
            assessments(decision);
        }
        for (FraudRuleType rule : FraudRuleType.values()) {
            triggers(rule);
        }
        replays();
        for (Failure failure : Failure.values()) {
            failures(failure);
        }
    }

    void assessed(AssessmentResponse assessment, long nanoseconds) {
        assessments(assessment.decision()).record(nanoseconds, TimeUnit.NANOSECONDS);
        assessment.triggeredRules().forEach(rule -> triggers(rule.ruleCode()).increment());
    }

    void replayed() {
        replays().increment();
    }

    void failed(Failure failure) {
        failures(failure).increment();
    }

    private Timer assessments(RiskDecision decision) {
        return Timer.builder("payengine.fraud.assessments")
                .description("New assessments and how long they took, including waiting for the account")
                .tag("decision", decision.name()).register(registry);
    }

    private Counter triggers(FraudRuleType rule) {
        return Counter.builder("payengine.fraud.rules.triggered")
                .description("Assessments in which a rule was triggered").tag("rule", rule.name()).register(registry);
    }

    private Counter replays() {
        return Counter.builder("payengine.fraud.assessments.replayed")
                .description("Requests that were answered with an earlier assessment").register(registry);
    }

    private Counter failures(Failure failure) {
        return Counter.builder("payengine.fraud.assessments.failed").tag("reason", failure.name())
                .description("Requests without an assessment, which the payment service repeats or holds")
                .register(registry);
    }

    enum Failure {
        /** The payment was assessed before with other details. */
        CONFLICT,
        /** The database was busy or not available. */
        DATABASE,
        UNEXPECTED
    }
}
