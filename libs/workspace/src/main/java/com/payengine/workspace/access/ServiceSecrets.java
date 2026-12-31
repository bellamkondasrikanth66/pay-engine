package com.payengine.workspace.access;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The secrets that this service needs. It does not start if one of them is missing or could be guessed. */
class ServiceSecrets {

    static final int SHORTEST = 32;

    private final Map<CallingService, String> secrets;

    ServiceSecrets(Map<CallingService, String> secrets, Set<CallingService> needed) {
        Set<String> distinct = new HashSet<>();
        for (CallingService service : needed) {
            String secret = secrets.getOrDefault(service, "");
            if (secret.length() < SHORTEST || secret.chars().distinct().count() < 8) {
                throw new IllegalStateException(problem(service, "must be a random value of at least " + SHORTEST
                        + " characters"));
            }
            if (!distinct.add(secret)) {
                throw new IllegalStateException(problem(service, "is also used by another service"));
            }
        }
        this.secrets = Map.copyOf(secrets);
    }

    private static String problem(CallingService service, String problem) {
        return "The secret of " + service.id() + ", payengine.service-access.secrets." + service.id() + ", " + problem
                + ". Run ./scripts/init-env.sh to create missing ones";
    }

    String of(CallingService service) {
        return secrets.get(service);
    }
}
