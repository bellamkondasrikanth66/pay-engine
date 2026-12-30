package com.payengine.fraud.scoring;

/** What should happen to a payment. */
public enum RiskDecision {
    ALLOW,
    /** Hold the payment. Someone has to look at it before any money moves. */
    REVIEW,
    BLOCK
}
