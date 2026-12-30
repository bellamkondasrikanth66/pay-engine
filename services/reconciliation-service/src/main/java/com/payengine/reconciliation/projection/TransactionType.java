package com.payengine.reconciliation.projection;

public enum TransactionType {
    /** Brings money into the system. It has no payment, by design. */
    DEPOSIT,
    TRANSFER,
    REVERSAL
}
