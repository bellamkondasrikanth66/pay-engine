package com.payengine.gateway.session;

import reactor.core.publisher.Mono;

import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.csrf.DefaultCsrfToken;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Each session has one token, which only our own page can read. It has to repeat it in a header. */
@Component
class SessionCsrfTokens implements ServerCsrfTokenRepository {

    static final String HEADER = "X-CSRF-Token";

    private final VisitorSessions sessions;

    SessionCsrfTokens(VisitorSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public Mono<CsrfToken> loadToken(ServerWebExchange exchange) {
        return sessions.current(exchange).map(session -> new DefaultCsrfToken(HEADER, "_csrf", session.csrfToken()));
    }

    /** Never stored: without a session there is nothing to protect. */
    @Override
    public Mono<CsrfToken> generateToken(ServerWebExchange exchange) {
        return Mono.just(new DefaultCsrfToken(HEADER, "_csrf", SessionTokens.create()));
    }

    @Override
    public Mono<Void> saveToken(ServerWebExchange exchange, CsrfToken token) {
        return Mono.empty();
    }
}
