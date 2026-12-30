package com.payengine.reconciliation.verification;

import java.util.List;

/** What the rules say about one subject. The discrepancies are empty unless something differs. */
record Comparison(Outcome outcome, List<Discrepancy> discrepancies) {

    static Comparison of(Outcome outcomeIfConsistent, List<Discrepancy> discrepancies) {
        return new Comparison(discrepancies.isEmpty() ? outcomeIfConsistent : outcomeOf(discrepancies),
                List.copyOf(discrepancies));
    }

    static Outcome outcomeOf(List<Discrepancy> discrepancies) {
        return discrepancies.stream().allMatch(item -> item.type() == DiscrepancyType.UNKNOWN_OR_INCONCLUSIVE)
                ? Outcome.INCONCLUSIVE : Outcome.DISCREPANCY;
    }
}
