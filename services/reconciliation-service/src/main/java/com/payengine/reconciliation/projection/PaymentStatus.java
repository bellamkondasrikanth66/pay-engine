package com.payengine.reconciliation.projection;

/** The payment service's statuses, and what each of them says about the ledger. */
public enum PaymentStatus {
    INITIATED(Expectation.OPEN),
    VALIDATING(Expectation.OPEN),
    PROCESSING(Expectation.OPEN),
    RETRY_SCHEDULED(Expectation.OPEN),
    PENDING_CONFIRMATION(Expectation.OPEN),
    COMPLETED(Expectation.TRANSFER),
    REFUND_PENDING(Expectation.TRANSFER),
    REFUNDED(Expectation.TRANSFER),
    REJECTED(Expectation.NO_TRANSFER),
    FAILED(Expectation.NO_TRANSFER),
    /** Depends on whether the transfer or only its refund is in question. */
    MANUAL_REVIEW(Expectation.OPEN),
    FRAUD_REVIEW(Expectation.HELD);

    private final Expectation expectation;

    PaymentStatus(Expectation expectation) {
        this.expectation = expectation;
    }

    public Expectation expectation() {
        return expectation;
    }

    public enum Expectation {
        /** There must be exactly one transfer. */
        TRANSFER,
        /** It is certain that there is no transfer. */
        NO_TRANSFER,
        /** No transfer may exist before someone has decided about the payment. */
        HELD,
        /** The payment is not finished, so there may be a transfer that it does not know yet. */
        OPEN
    }
}
