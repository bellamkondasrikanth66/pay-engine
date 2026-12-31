package com.payengine.account.demo;

/** How far the preparation of a workspace has come. Every stage can be repeated without a second effect. */
enum DemoStage {
    /** Every service learns about the workspace. */
    REGISTRATION,
    /** Customers and their accounts are created. */
    ACCOUNTS,
    /** The accounts get their wallets and their first deposits. */
    BALANCES,
    /** Payments are sent and one of them is refunded. */
    ACTIVITY,
    /** The notifications about those payments arrive. */
    NOTIFICATIONS
}
