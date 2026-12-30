package com.payengine.reconciliation.verification;

import java.time.Instant;
import java.util.List;

import com.payengine.reconciliation.projection.Subject;

/**
 * The result of verifying one subject.
 *
 * @param confirmed differences that both services confirmed and that are no normal delay
 * @param settling differences that are too new, or that changed while they were examined
 * @param recheckAt when to look again, or null if that is not necessary
 * @param evidence what the judgement is based on
 */
public record Judgement(Subject subject, Outcome outcome, List<Discrepancy> confirmed, List<Discrepancy> settling,
        Instant recheckAt, String evidence) {

    static Judgement consistent(Subject subject, Outcome outcome, String evidence) {
        return new Judgement(subject, outcome, List.of(), List.of(), null, evidence);
    }

    /** The same result for a ledger transaction whose payment was judged. */
    Judgement appliedTo(Subject transaction) {
        return new Judgement(transaction, outcome, List.of(), List.of(), recheckAt, evidence);
    }
}
