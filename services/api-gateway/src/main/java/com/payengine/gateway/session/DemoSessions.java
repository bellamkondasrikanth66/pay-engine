package com.payengine.gateway.session;

import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.gateway.ratelimit.ClientRateLimits;
import com.payengine.gateway.ratelimit.RateCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ServerWebExchange;

/**
 * Keeps the visitor's session and the workspace behind it in step. The account service decides
 * about workspaces, and it always changes first. If the session cannot follow, it ends sooner or
 * points to a workspace that nobody can use, but it never gives access to anything else.
 */
@Service
class DemoSessions {

    private static final Logger log = LoggerFactory.getLogger(DemoSessions.class);

    private final VisitorSessions sessions;

    private final DemoWorkspaceClient workspaces;

    private final ClientRateLimits limits;

    private final DevelopmentAccess development;

    DemoSessions(VisitorSessions sessions, DemoWorkspaceClient workspaces, ClientRateLimits limits,
            DevelopmentAccess development) {
        this.sessions = sessions;
        this.workspaces = workspaces;
        this.limits = limits;
        this.development = development;
    }

    /** Somebody who has a session keeps it. Only a launch that creates a workspace counts for the limit. */
    Mono<DemoSession> launch(ServerWebExchange exchange, String key) {
        return limits.checkAddress(exchange, RateCategory.DEMO_SESSION).then(sessions.current(exchange)
                .flatMap(session -> describe(exchange, session))
                .filter(session -> session.status() != DemoSession.Status.NONE)
                .switchIfEmpty(Mono.defer(() -> workspaces.findLaunch(exchange, key)
                        .switchIfEmpty(Mono.defer(() -> limits.checkAddress(exchange, RateCategory.DEMO_LAUNCH)
                                .then(workspaces.launch(exchange, key))))
                        .flatMap(workspace -> sessions.start(exchange, workspace)
                                .map(session -> describe(exchange, session, workspace))))));
    }

    Mono<DemoSession> describe(ServerWebExchange exchange) {
        return limits.checkAddress(exchange, RateCategory.DEMO_SESSION).then(sessions.current(exchange)
                .flatMap(session -> describe(exchange, session))
                .switchIfEmpty(Mono.fromSupplier(() -> none(exchange))));
    }

    Mono<DemoSession> extend(ServerWebExchange exchange) {
        return required(exchange).flatMap(session -> workspaces.extend(exchange, session.workspaceId())
                .switchIfEmpty(Mono.error(DemoSessions::ended))
                .flatMap(workspace -> sessions.update(session, workspace)
                        .switchIfEmpty(Mono.error(DemoSessions::replaced))
                        .map(updated -> describe(exchange, updated, workspace))));
    }

    Mono<DemoSession> reset(ServerWebExchange exchange, int generation) {
        return required(exchange).flatMap(session -> {
            if (session.generation() - 1 == generation) {
                // Repeated after a lost response, or by a second click.
                return describe(exchange, session);
            }
            if (session.generation() != generation) {
                return Mono.error(replaced());
            }
            return limitReset(exchange, session)
                    .then(workspaces.replace(exchange, session.workspaceId()))
                    .switchIfEmpty(Mono.error(DemoSessions::ended))
                    .flatMap(workspace -> sessions.update(session, workspace)
                            .switchIfEmpty(Mono.defer(() -> afterLostRace(exchange, session, workspace)))
                            .map(updated -> describe(exchange, updated, workspace)));
        });
    }

    /** The session ends even if the account service is not available. The workspace then expires by itself. */
    Mono<Void> exit(ServerWebExchange exchange) {
        return sessions.current(exchange).flatMap(session -> sessions.end(exchange, session)
                        .then(retire(exchange, session)))
                .then(Mono.fromRunnable(() -> sessions.forget(exchange)));
    }

    /** Another request has reset the same workspace, or the visitor has left at the same time. */
    private Mono<VisitorSession> afterLostRace(ServerWebExchange exchange, VisitorSession old,
            DemoWorkspace workspace) {
        return sessions.reload(old).filter(current -> current.workspaceId().equals(workspace.id()))
                .switchIfEmpty(Mono.defer(() -> retire(exchange, old.with(workspace)).then(Mono.error(ended()))));
    }

    /** A visitor whose workspace could not be prepared does not pay for another attempt. */
    private Mono<Void> limitReset(ServerWebExchange exchange, VisitorSession session) {
        Mono<DemoWorkspace.Status> status = session.ready() ? Mono.just(DemoWorkspace.Status.READY)
                : workspaces.get(exchange, session.workspaceId()).map(DemoWorkspace::status);
        return status.filter(current -> current != DemoWorkspace.Status.FAILED)
                .flatMap(current -> limits.check(exchange, RateCategory.DEMO_RESET, "session:" + session.id()));
    }

    private Mono<Void> retire(ServerWebExchange exchange, VisitorSession session) {
        return workspaces.retire(exchange, session.workspaceId()).onErrorComplete(ex -> {
            log.atWarn().addKeyValue("workspaceId", session.workspaceId())
                    .log("Demo workspace was not ended and will expire by itself");
            return true;
        });
    }

    private Mono<VisitorSession> required(ServerWebExchange exchange) {
        return limits.checkAddress(exchange, RateCategory.DEMO_SESSION)
                .then(sessions.current(exchange)).switchIfEmpty(Mono.error(DemoSessions::ended));
    }

    /** Asks the account service only until the workspace is ready. */
    private Mono<DemoSession> describe(ServerWebExchange exchange, VisitorSession session) {
        if (session.ready()) {
            return Mono.just(DemoSession.of(session, DemoSession.Status.READY, null, development.isOffered(exchange)));
        }
        return workspaces.get(exchange, session.workspaceId())
                .filter(workspace -> workspace.status() != DemoWorkspace.Status.ENDED)
                .flatMap(workspace -> workspace.status() != DemoWorkspace.Status.READY
                        ? Mono.just(describe(exchange, session, workspace))
                        : sessions.update(session, workspace).map(updated -> describe(exchange, updated, workspace)))
                .switchIfEmpty(Mono.defer(() -> sessions.reload(session)
                        .filter(current -> current.generation() != session.generation())
                        .flatMap(current -> describe(exchange, current))
                        .switchIfEmpty(Mono.defer(() -> sessions.end(exchange, session)
                                .then(Mono.fromSupplier(() -> none(exchange)))))));
    }

    private DemoSession describe(ServerWebExchange exchange, VisitorSession session, DemoWorkspace workspace) {
        DemoSession.Status status = switch (workspace.status()) {
            case PROVISIONING -> DemoSession.Status.PREPARING;
            case READY -> DemoSession.Status.READY;
            case FAILED -> DemoSession.Status.FAILED;
            case ENDED -> throw ended();
        };
        return DemoSession.of(session, status,
                status == DemoSession.Status.PREPARING ? workspace.stage() : null, development.isOffered(exchange));
    }

    private DemoSession none(ServerWebExchange exchange) {
        if (sessions.hasCookie(exchange)) {
            sessions.forget(exchange);
        }
        return DemoSession.none(development.isOffered(exchange));
    }

    private static GatewayException ended() {
        return new GatewayException(GatewayError.SESSION_REQUIRED, "The session has ended.");
    }

    private static GatewayException replaced() {
        return new GatewayException(GatewayError.WORKSPACE_REPLACED,
                "The demo was reset in the meantime. Load the session again.");
    }
}
