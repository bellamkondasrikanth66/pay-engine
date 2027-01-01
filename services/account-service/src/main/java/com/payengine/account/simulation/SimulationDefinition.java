package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What a scenario does. Nothing in it can be chosen by a visitor.
 *
 * @param initialBalance of the paying account, or null if the scenario moves no money
 * @param amount         of each payment, or null
 * @param requests       how many requests are sent to create payments or refunds
 * @param payments       how many payments can be created, which count against the visitor's limit
 * @param typicalDuration measured, see docs/architecture/simulation-lab.md
 */
record SimulationDefinition(
        String id,
        String title,
        String description,
        Category category,
        String concept,
        ExecutionType executionType,
        List<String> services,
        BigDecimal initialBalance,
        BigDecimal amount,
        int requests,
        int payments,
        List<String> expectedResults,
        Duration typicalDuration) {

    static final int MAX_PAYMENTS = 5;

    private static final Pattern ID = Pattern.compile("[a-z]+(-[a-z]+)*");

    SimulationDefinition {
        if (!ID.matcher(id).matches() || id.length() > 40) {
            throw new IllegalArgumentException("Invalid ID: " + id);
        }
        if (executionType == ExecutionType.RECORDED) {
            throw new IllegalArgumentException("A scenario is executed. Only a recording is recorded: " + id);
        }
        if (payments < 0 || payments > MAX_PAYMENTS || requests > MAX_PAYMENTS) {
            throw new IllegalArgumentException("Too many payments or requests: " + id);
        }
        if (payments > 0 && (initialBalance == null || amount == null || amount.signum() <= 0)) {
            throw new IllegalArgumentException("A payment needs a balance and an amount: " + id);
        }
        if (services.isEmpty() || expectedResults.isEmpty()) {
            throw new IllegalArgumentException("Incomplete: " + id);
        }
        services = List.copyOf(services);
        expectedResults = List.copyOf(expectedResults);
    }

    enum Category {
        PAYMENT_RELIABILITY, CONCURRENCY, FRAUD_DETECTION, FAILURE_RECOVERY, FINANCIAL_INTEGRITY
    }
}
