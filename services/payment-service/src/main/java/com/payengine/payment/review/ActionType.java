package com.payengine.payment.review;

/** What an operator can do. None of these states an outcome that the ledger has not confirmed. */
enum ActionType {
    APPROVE,
    REJECT,
    /** Has a held payment screened that the fraud service has never assessed. */
    RETRY_ASSESSMENT,
    /** Asks the ledger what became of a payment or refund. */
    RECHECK_LEDGER
}
