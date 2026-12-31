package com.payengine.workspace.access;

import java.util.Map;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param localDevelopment whether requests without credentials are accepted from this computer. They
 *        reach every endpoint and always belong to the development workspace.
 * @param secrets what this service proves its own identity with, and what its callers have to know
 */
@ConfigurationProperties("payengine.service-access")
public record ServiceAccessProperties(boolean localDevelopment, Map<CallingService, String> secrets) {

    public ServiceAccessProperties {
        secrets = Map.copyOf(Objects.requireNonNullElse(secrets, Map.of()));
    }

    /** Keeps the secrets out of logs. */
    @Override
    public String toString() {
        return "ServiceAccessProperties[localDevelopment=" + localDevelopment + ", secrets of " + secrets.keySet()
                + "]";
    }
}
