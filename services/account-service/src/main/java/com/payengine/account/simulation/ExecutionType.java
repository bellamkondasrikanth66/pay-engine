package com.payengine.account.simulation;

/** How a result came about. Every result says so, and none of them may claim to be another one. */
public enum ExecutionType {
    /** Normal requests to the running services. */
    LIVE,
    /** The same, but one payment meets a failure that the scenario asked for. */
    CONTROLLED_FAILURE,
    /** An earlier run in a test environment. It is never the result of a visitor's run. */
    RECORDED
}
