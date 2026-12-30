package com.payengine.payment.review;

import java.util.Set;

import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentStatus;

/** Why something waits for an operator, and what the operator can do about it. */
enum ReviewCategory {
    /** The fraud service assessed the payment and asked for a review. */
    FRAUD_DECISION(Set.of(ActionType.APPROVE, ActionType.REJECT)),
    /** The fraud service never assessed the payment, so there is nothing to approve. */
    FRAUD_SCREENING_UNAVAILABLE(Set.of(ActionType.RETRY_ASSESSMENT, ActionType.REJECT)),
    /** The transfer may or may not have happened. */
    PAYMENT_OUTCOME(Set.of(ActionType.RECHECK_LEDGER)),
    /** The transfer is complete, but its refund may or may not have happened. */
    REFUND_OUTCOME(Set.of(ActionType.RECHECK_LEDGER));

    private final Set<ActionType> actions;

    ReviewCategory(Set<ActionType> actions) {
        this.actions = actions;
    }

    /** Null if the payment does not wait for an operator. */
    static ReviewCategory of(Payment payment) {
        if (payment.getStatus() == PaymentStatus.FRAUD_REVIEW) {
            return payment.getFraudAssessment() == null ? FRAUD_SCREENING_UNAVAILABLE : FRAUD_DECISION;
        }
        if (payment.getStatus() == PaymentStatus.MANUAL_REVIEW) {
            return payment.getLedgerTransactionId() == null ? PAYMENT_OUTCOME : REFUND_OUTCOME;
        }
        return null;
    }

    Set<ActionType> actions() {
        return actions;
    }
}
