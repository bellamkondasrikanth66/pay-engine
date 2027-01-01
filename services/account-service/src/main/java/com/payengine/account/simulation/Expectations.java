package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.payengine.account.simulation.SimulationEvidence.Expectation;
import com.payengine.account.simulation.SimulationEvidence.Outcome;

/** Compares what a scenario promises with what was observed, and decides about its result. */
final class Expectations {

    private static final String UNKNOWN = "Not verified";

    private final List<Expectation> list = new ArrayList<>();

    /** @param actual null if it could not be observed */
    Expectations count(String title, long expected, Long actual) {
        return add(title, Long.toString(expected), actual == null ? null : Long.toString(actual),
                actual != null && actual == expected);
    }

    Expectations atLeast(String title, long expected, long actual) {
        return add(title, "At least " + expected, Long.toString(actual), actual >= expected);
    }

    /** Scale does not matter: 100 and 100.00 are the same amount. */
    Expectations money(String title, BigDecimal expected, BigDecimal actual) {
        return add(title, format(expected), actual == null ? null : format(actual),
                actual != null && actual.compareTo(expected) == 0);
    }

    Expectations text(String title, String expected, String actual) {
        return add(title, expected, actual, expected.equals(actual));
    }

    /** @param holds null if it could not be observed */
    Expectations holds(String title, String expected, Boolean holds, String actual) {
        return add(title, expected, holds == null ? null : actual, Boolean.TRUE.equals(holds));
    }

    private Expectations add(String title, String expected, String actual, boolean confirmed) {
        Outcome outcome = actual == null ? Outcome.NOT_VERIFIED : confirmed ? Outcome.CONFIRMED : Outcome.CONTRADICTED;
        list.add(new Expectation(title, expected, actual == null ? UNKNOWN : actual, outcome));
        return this;
    }

    List<Expectation> list() {
        return list;
    }

    /** One contradiction is enough to fail, and one gap is enough not to pass. */
    static SimulationStatus judge(List<Expectation> expectations) {
        if (expectations.stream().anyMatch(each -> each.outcome() == Outcome.CONTRADICTED)) {
            return SimulationStatus.FAILED;
        }
        boolean complete = !expectations.isEmpty()
                && expectations.stream().allMatch(each -> each.outcome() == Outcome.CONFIRMED);
        return complete ? SimulationStatus.PASSED : SimulationStatus.INCONCLUSIVE;
    }

    static String format(BigDecimal amount) {
        DecimalFormat format = new DecimalFormat("$#,##0.00;-$#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        format.setRoundingMode(RoundingMode.UNNECESSARY);
        return format.format(amount);
    }
}
