package com.payengine.gateway.session;

import java.util.regex.Pattern;

import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import reactor.core.publisher.Mono;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

/** The visitor's own session. None of these requests has a body. */
@RestController
@RequestMapping(DemoSessionController.PATH)
class DemoSessionController {

    static final String PATH = "/api/v1/demo/sessions";

    /** Random and long enough that nobody can guess the key of another visitor's launch. */
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private final DemoSessions sessions;

    DemoSessionController(DemoSessions sessions) {
        this.sessions = sessions;
    }

    /** Repeating it with the same key leads to the same workspace, for example after a lost response. */
    @PostMapping
    Mono<DemoSession> launch(@RequestHeader(name = "Idempotency-Key", defaultValue = "") String key,
            ServerWebExchange exchange) {
        if (!UUID.matcher(key).matches()) {
            return Mono.error(new GatewayException(GatewayError.BAD_REQUEST,
                    "The header Idempotency-Key must be a random UUID."));
        }
        return sessions.launch(exchange, SessionTokens.hash(key));
    }

    /** Does not extend the session, so that a page can ask as often as it needs to. */
    @GetMapping("/current")
    Mono<DemoSession> describe(ServerWebExchange exchange) {
        return sessions.describe(exchange);
    }

    @PostMapping("/current/extend")
    Mono<DemoSession> extend(ServerWebExchange exchange) {
        return sessions.extend(exchange);
    }

    /** The generation names the workspace to replace, so a repetition does not replace the next one. */
    @PostMapping("/current/reset")
    Mono<DemoSession> reset(@RequestHeader(VisitorWorkspaceFilter.GENERATION) int generation,
            ServerWebExchange exchange) {
        return sessions.reset(exchange, generation);
    }

    @DeleteMapping("/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    Mono<Void> exit(ServerWebExchange exchange) {
        return sessions.exit(exchange);
    }
}
