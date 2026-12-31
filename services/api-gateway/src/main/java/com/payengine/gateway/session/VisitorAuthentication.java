package com.payengine.gateway.session;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

/** An anonymous visitor with a session. */
class VisitorAuthentication extends AbstractAuthenticationToken {

    static final String ROLE = "VISITOR";

    private final transient VisitorSession session;

    VisitorAuthentication(VisitorSession session) {
        super(AuthorityUtils.createAuthorityList("ROLE_" + ROLE));
        this.session = session;
        setAuthenticated(true);
    }

    VisitorSession session() {
        return session;
    }

    @Override
    public Object getPrincipal() {
        return "visitor";
    }

    @Override
    public Object getCredentials() {
        return null;
    }
}
