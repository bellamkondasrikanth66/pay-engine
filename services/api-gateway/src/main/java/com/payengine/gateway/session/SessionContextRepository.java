package com.payengine.gateway.session;

import reactor.core.publisher.Mono;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.server.context.ServerSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Tells Spring Security who sent a request. */
@Component
class SessionContextRepository implements ServerSecurityContextRepository {

    private final VisitorSessions sessions;

    private final DevelopmentAccess development;

    SessionContextRepository(VisitorSessions sessions, DevelopmentAccess development) {
        this.sessions = sessions;
        this.development = development;
    }

    @Override
    public Mono<SecurityContext> load(ServerWebExchange exchange) {
        if (development.isRequested(exchange)) {
            return Mono.just(new SecurityContextImpl(DevelopmentAccess.authentication()));
        }
        return sessions.current(exchange).map(session -> new SecurityContextImpl(new VisitorAuthentication(session)));
    }

    /** Sessions are only created on purpose, when a visitor launches the demo. */
    @Override
    public Mono<Void> save(ServerWebExchange exchange, SecurityContext context) {
        return Mono.empty();
    }
}
