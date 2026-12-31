package com.payengine.reconciliation.run;

/** What a finished run says about the records. Only {@link #CLEAN} means that nothing is open. */
public enum RunResult {
    CLEAN,
    /** The only differences are historical exceptions or test artifacts that an operator acknowledged. */
    ACKNOWLEDGED_EXCEPTIONS,
    /** No confirmed difference, but some payments are unfinished or some differences are too new. */
    UNDECIDED_RECORDS,
    /** There are confirmed findings, from this run or an earlier one. */
    DISCREPANCIES,
    /** Not everything was examined, so the run proves nothing about the rest. */
    INCOMPLETE
}
