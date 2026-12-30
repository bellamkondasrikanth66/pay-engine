package com.payengine.reconciliation.projection;

import java.util.UUID;

/** What is verified as a whole: a payment with its refunds, or one ledger transaction. */
public record Subject(Type type, UUID id) {

    public enum Type {
        PAYMENT,
        LEDGER_TRANSACTION,
        /** The ledger's own consistency, which is always checked for the whole ledger. */
        LEDGER
    }

    public static Subject payment(UUID id) {
        return new Subject(Type.PAYMENT, id);
    }

    public static Subject transaction(UUID id) {
        return new Subject(Type.LEDGER_TRANSACTION, id);
    }
}
