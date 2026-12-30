package com.payengine.payment.idempotency;

/** Rules for free text from clients. They match the ledger's, which receives the same text. */
public final class ClientText {

    public static final int MAX_LENGTH = 255;

    public static final String PATTERN = "\\P{Cntrl}*";

    public static final String PATTERN_MESSAGE = "must not contain control characters";

    private ClientText() {
    }

    /** Leaves out surrounding whitespace, and treats blank text as none. */
    public static String normalize(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
