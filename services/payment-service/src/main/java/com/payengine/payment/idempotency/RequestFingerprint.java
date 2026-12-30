package com.payengine.payment.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Identifies the meaning of a request, not its JSON text. Callers pass parsed values, so
 * field order, whitespace and forms such as 10 and 10.00 make no difference.
 */
public final class RequestFingerprint {

    private RequestFingerprint() {
    }

    public static String of(Object... values) {
        StringBuilder canonical = new StringBuilder();
        for (Object value : values) {
            if (value == null) {
                canonical.append("-;");
            }
            else {
                // The length keeps values with separators in them from running together.
                String text = value.toString();
                canonical.append(text.length()).append(':').append(text).append(';');
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
