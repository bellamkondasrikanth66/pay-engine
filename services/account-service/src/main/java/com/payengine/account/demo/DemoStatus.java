package com.payengine.account.demo;

enum DemoStatus {
    PROVISIONING,
    READY,
    /** The preparation was given up. The visitor can ask for another workspace. */
    FAILED,
    /** Expired, replaced or left by the visitor. It never becomes usable again. */
    ENDED
}
