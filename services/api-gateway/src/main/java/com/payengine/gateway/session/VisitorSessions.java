package com.payengine.gateway.session;

import java.time.Duration;
import java.time.Instant;

import reactor.core.publisher.Mono;

import org.springframework.http.HttpCookie;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Connects requests with sessions through a cookie that scripts cannot read. */
@Component
class VisitorSessions {

    private static final String ATTRIBUTE = VisitorSessions.class.getName();

    private final SessionStore store;

    private final boolean secure;

    private final String cookieName;

    VisitorSessions(SessionStore store, SessionProperties properties) {
        this.store = store;
        this.secure = properties.secureCookie();
        // Browsers accept this prefix only from the host itself and over HTTPS.
        this.cookieName = secure ? "__Host-payengine-session" : "payengine-session";
    }

    /** Several parts of the gateway need it, but Redis is asked only once for each request. */
    Mono<VisitorSession> current(ServerWebExchange exchange) {
        Mono<VisitorSession> session = exchange.getAttribute(ATTRIBUTE);
        if (session == null) {
            HttpCookie cookie = exchange.getRequest().getCookies().getFirst(cookieName);
            session = cookie == null || cookie.getValue().isBlank() ? Mono.empty()
                    : store.find(SessionTokens.hash(cookie.getValue())).cache();
            exchange.getAttributes().put(ATTRIBUTE, session);
        }
        return session;
    }

    boolean hasCookie(ServerWebExchange exchange) {
        return exchange.getRequest().getCookies().containsKey(cookieName);
    }

    /** The token is always new, so that nobody can prepare one for somebody else. */
    Mono<VisitorSession> start(ServerWebExchange exchange, DemoWorkspace workspace) {
        String token = SessionTokens.create();
        VisitorSession session = new VisitorSession(SessionTokens.hash(token), workspace.id(),
                workspace.generation(), workspace.status() == DemoWorkspace.Status.READY, SessionTokens.create(),
                Instant.now(), workspace.expiresAt(), workspace.endsAt());
        return store.create(session).then(Mono.fromSupplier(() -> {
            exchange.getResponse().addCookie(cookie(token, Duration.between(Instant.now(), workspace.endsAt())));
            return session;
        }));
    }

    /** Empty if the session has ended or was reset by another request. */
    Mono<VisitorSession> update(VisitorSession session, DemoWorkspace workspace) {
        VisitorSession updated = session.with(workspace);
        return store.update(updated, session.generation()).filter(Boolean::booleanValue).map(stored -> updated);
    }

    /** Reads the session once more, after another request has changed it. */
    Mono<VisitorSession> reload(VisitorSession session) {
        return store.find(session.id());
    }

    Mono<Void> end(ServerWebExchange exchange, VisitorSession session) {
        return store.delete(session.id()).then(Mono.fromRunnable(() -> forget(exchange)));
    }

    void forget(ServerWebExchange exchange) {
        exchange.getResponse().addCookie(cookie("", Duration.ZERO));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(cookieName, value).httpOnly(true).secure(secure).sameSite("Strict").path("/")
                .maxAge(maxAge).build();
    }
}
