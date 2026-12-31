package com.payengine.reconciliation.investigation;

/** What happened to a case. The first four result from evidence, the others from operators. */
public enum EntryType {
    OPENED,
    EVIDENCE_CHANGED,
    RESOLVED,
    REOPENED,
    INVESTIGATION_STARTED,
    NOTE_ADDED,
    RECHECKED,
    ACKNOWLEDGED,
    CLASSIFIED_AS_TEST_ARTIFACT
}
