package com.payengine.gateway.ratelimit;

/** Each client has one quota for each of these. Being few, they can also label metrics. */
public enum RateCategory {
    GENERAL_READ,
    ACCOUNT_CREATION,
    PAYMENT_CREATION,
    REFUND_CREATION,
    FRAUD_ANALYTICS,
    RECONCILIATION_ANALYTICS,
    NOTIFICATION_READ,
    NOTIFICATION_UPDATE,
    SIMULATION_START,
    /** A page asks about a running simulation once per second. */
    SIMULATION_READ,
    /** Requests about the session itself. */
    DEMO_SESSION,
    /** New workspaces for one address. */
    DEMO_LAUNCH,
    /** New workspaces within one session. */
    DEMO_RESET
}
