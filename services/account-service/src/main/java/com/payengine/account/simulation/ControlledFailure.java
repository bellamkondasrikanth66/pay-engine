package com.payengine.account.simulation;

/** The failures that the payment service knows. It applies them to one payment, and only once. */
enum ControlledFailure {
    LEDGER_RESPONSE_LOST, LEDGER_UNAVAILABLE, NOTIFICATION_DELAYED;

    static final String HEADER = "X-Controlled-Failure";
}
