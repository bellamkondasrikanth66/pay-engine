package com.payengine.payment.review;

enum ActionOutcome {
    ACCEPTED,
    /** The action was not allowed in this situation and changed nothing. */
    REFUSED,
    /** The ledger has exactly the expected transaction, so the payment or refund is complete. */
    CONFIRMED,
    /** The ledger has a transaction with this reference and other details. */
    MISMATCH,
    /** The ledger has no transaction with this reference so far. The outcome stays open. */
    NOT_FOUND,
    /** The ledger did not answer. */
    UNAVAILABLE
}
