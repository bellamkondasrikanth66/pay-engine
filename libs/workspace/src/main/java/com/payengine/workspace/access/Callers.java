package com.payengine.workspace.access;

import java.util.Optional;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who sent the current request, as established from its credentials. */
public final class Callers {

    private Callers() {
    }

    /** Whether the request comes from a client of the API gateway, and not from a service of its own accord. */
    public static boolean isClient() {
        return is(CallingService.API_GATEWAY);
    }

    /** Whether the request comes from this service. A local request without credentials comes from none. */
    public static boolean is(CallingService service) {
        return find(SecurityContextHolder.getContext().getAuthentication()).filter(service::equals).isPresent();
    }

    static Optional<CallingService> find(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }
        for (CallingService service : CallingService.values()) {
            if (service.id().equals(authentication.getName())) {
                return Optional.of(service);
            }
        }
        return Optional.empty();
    }
}
