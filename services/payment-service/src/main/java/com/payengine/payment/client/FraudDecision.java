package com.payengine.payment.client;

/** What the fraud service decided about a payment. */
public enum FraudDecision {
    /** The payment may be sent to the ledger. */
    ALLOW,
    /** Someone has to look at the payment before any money moves. */
    REVIEW,
    /** The payment must not be sent to the ledger. */
    BLOCK
}
