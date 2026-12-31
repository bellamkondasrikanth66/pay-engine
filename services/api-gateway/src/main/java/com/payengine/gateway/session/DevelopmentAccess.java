package com.payengine.gateway.session;

import com.payengine.gateway.GatewayProperties;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * The way to the development workspace. It has to be switched on, works on this computer only, and
 * has to be asked for in every request, so that a visitor without a session never ends up there.
 */
@Component
class DevelopmentAccess {

    /** Another website cannot send it, because its browser would first ask for permission. */
    static final String HEADER = "X-Development-Access";

    static final String ROLE = "DEVELOPER";

    private final boolean allowed;

    DevelopmentAccess(GatewayProperties properties) {
        this.allowed = properties.localDevelopment();
    }

    boolean isOffered(ServerWebExchange exchange) {
        return allowed && LocalClients.isLocal(exchange.getRequest());
    }

    boolean isRequested(ServerWebExchange exchange) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        return "true".equals(headers.getFirst(HEADER)) && isOffered(exchange);
    }

    static Authentication authentication() {
        return UsernamePasswordAuthenticationToken.authenticated("developer", null,
                AuthorityUtils.createAuthorityList("ROLE_" + ROLE));
    }
}
