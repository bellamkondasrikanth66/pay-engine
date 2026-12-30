package com.payengine.operator;

import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Who may use operator functions. They are off unless they are enabled explicitly, and an
 * enabled service does not start with a password that is missing, short or a known default.
 */
@ConfigurationProperties("payengine.operator")
public record OperatorProperties(boolean enabled, String name, String password) {

    private static final int SHORTEST_PASSWORD = 32;

    public OperatorProperties {
        name = Objects.requireNonNullElse(name, "");
        password = Objects.requireNonNullElse(password, "");
        if (enabled && !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("payengine.operator.name must consist of 1 to 64 letters, digits, "
                    + "dots, underscores or hyphens");
        }
        if (enabled && (password.length() < SHORTEST_PASSWORD || password.chars().distinct().count() < 8)) {
            throw new IllegalArgumentException("payengine.operator.password must be a random value of at least "
                    + SHORTEST_PASSWORD + " characters. Run ./scripts/init-env.sh to create one");
        }
    }

    /** Keeps the password out of logs. */
    @Override
    public String toString() {
        return "OperatorProperties[enabled=" + enabled + ", name=" + name + "]";
    }
}
