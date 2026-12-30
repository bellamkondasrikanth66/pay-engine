package com.payengine.payment.workflow;

import java.security.SecureRandom;

/** Creates references that people can read out, without letters that look like digits. */
public final class References {

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    private static final int LENGTH = 12;

    private static final SecureRandom RANDOM = new SecureRandom();

    private References() {
    }

    /** There are 2^60 possible values. A unique constraint covers the remaining risk. */
    public static String generate(String prefix) {
        StringBuilder reference = new StringBuilder(prefix).append('-');
        for (int i = 0; i < LENGTH; i++) {
            reference.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return reference.toString();
    }
}
