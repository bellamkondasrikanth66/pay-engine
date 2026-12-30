package com.payengine.ledger.posting;

/** Rules shared by the optional description of every posting. */
final class Descriptions {

    static final int MAX_LENGTH = 255;

    static final String PATTERN = "\\P{Cntrl}*";

    static final String PATTERN_MESSAGE = "must not contain control characters";

    private Descriptions() {
    }

    /** Leaves out surrounding whitespace, and treats a blank description as none. */
    static String normalize(String description) {
        return description == null || description.isBlank() ? null : description.strip();
    }
}
