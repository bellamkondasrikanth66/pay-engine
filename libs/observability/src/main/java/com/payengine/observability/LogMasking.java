package com.payengine.observability;

import java.util.regex.Pattern;

import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * The last line of defence for logs that leave the process. The services do not log such values
 * themselves, but a message of a library could contain one.
 */
public class LogMasking implements StructuredLoggingJsonMembersCustomizer<Object> {

    static final String MASK = "***";

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,190}\\.[A-Za-z]{2,24}");

    private static final Pattern CREDENTIALS = Pattern.compile("(?i)\\b(Bearer|Basic) +[A-Za-z0-9._~+/=-]{8,}");

    /** A name, a separator and a value, as in headers, settings, connection strings and JSON. */
    private static final Pattern SECRET = Pattern.compile("(?i)((?:password|passwd|secret|token|api[_-]?key"
            + "|idempotency-?key|authorization|session(?:[_-]?id)?)\"?\\s*[=:]\\s*\"?)[^\\s\"&,;}\\]]{1,512}");

    /** One header can carry several, so nothing after its name is kept. */
    private static final Pattern COOKIES = Pattern.compile("(?i)(\\bcookie\"?\\s*[=:]\\s*).+");

    @Override
    public void customize(Members<Object> members) {
        members.applyingValueProcessor(ValueProcessor.of(String.class, LogMasking::mask));
    }

    static String mask(String text) {
        if (text.length() < 6) {
            return text;
        }
        String masked = text.indexOf('@') < 0 ? text : EMAIL.matcher(text).replaceAll(MASK);
        masked = CREDENTIALS.matcher(masked).replaceAll("$1 " + MASK);
        if (masked.indexOf('=') < 0 && masked.indexOf(':') < 0) {
            return masked;
        }
        return SECRET.matcher(COOKIES.matcher(masked).replaceAll("$1" + MASK)).replaceAll("$1" + MASK);
    }
}
