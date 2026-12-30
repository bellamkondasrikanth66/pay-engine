package com.payengine.payment.verification;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * The position after one row of a scan. Rows are ordered by time and then by ID, so the next
 * page never repeats or leaves out a row, whatever was stored in the meantime. Clients send it back
 * unchanged. Spring converts the request parameter and reports an invalid value as a 400.
 */
record ScanCursor(Instant time, UUID id) {

    public static ScanCursor valueOf(String text) {
        String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split("\\|", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Not a cursor");
        }
        return new ScanCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
    }

    @Override
    public String toString() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((time + "|" + id).getBytes(StandardCharsets.UTF_8));
    }
}
