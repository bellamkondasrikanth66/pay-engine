package com.payengine.gateway.support;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.payengine.gateway.support.TestGateway.Response;

import static org.assertj.core.api.Assertions.assertThat;

/** A browser that keeps the session cookie and repeats the token and the generation, as our page does. */
public class Visitor {

    public static final String SESSIONS = "/api/v1/demo/sessions";

    public static final String CURRENT = SESSIONS + "/current";

    public static final String COOKIE = "__Host-payengine-session";

    private final TestGateway gateway;

    public String token;

    public String csrf;

    public Integer generation;

    public Visitor(TestGateway gateway) {
        this.gateway = gateway;
    }

    public static Visitor with(TestGateway gateway, Registry registry, UUID workspace) {
        registry.launches(workspace, "READY");
        Visitor visitor = new Visitor(gateway);
        assertThat(visitor.launch().<String>json("$.status")).isEqualTo("READY");
        return visitor;
    }

    /** The same browser at another gateway, or after a restart. */
    public Visitor at(TestGateway other) {
        Visitor visitor = new Visitor(other);
        visitor.token = token;
        visitor.csrf = csrf;
        visitor.generation = generation;
        return visitor;
    }

    public Response launch() {
        return launch(UUID.randomUUID().toString());
    }

    public Response launch(String key) {
        return remember(send("POST", SESSIONS, null, "Idempotency-Key", key));
    }

    public Response describe() {
        return remember(send("GET", CURRENT, null));
    }

    public Response reset() {
        return remember(send("POST", CURRENT + "/reset", null));
    }

    public Response send(String method, String path, String body, String... headers) {
        return new Response(sendAsync(method, path, body, headers).join());
    }

    public CompletableFuture<HttpResponse<String>> sendAsync(String method, String path, String body,
            String... headers) {
        List<String> all = new ArrayList<>(List.of(headers));
        if (token != null) {
            all.addAll(List.of("Cookie", COOKIE + "=" + token));
        }
        if (csrf != null) {
            all.addAll(List.of("X-CSRF-Token", csrf));
        }
        if (generation != null) {
            all.addAll(List.of("X-Workspace-Generation", generation.toString()));
        }
        if (body != null) {
            all.addAll(List.of("Content-Type", "application/json"));
        }
        return gateway.sendAnonymously(method, path, body, all.toArray(String[]::new));
    }

    public Response pay() {
        return send("POST", "/api/v1/payments", TestGateway.PAYMENT, "Idempotency-Key", "key");
    }

    private Response remember(Response response) {
        String cookie = response.header("Set-Cookie");
        if (cookie != null) {
            token = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
        }
        if (response.status() == 200 && !response.<String>json("$.status").equals("NONE")) {
            csrf = response.json("$.csrfToken");
            generation = response.json("$.generation");
        }
        return response;
    }
}
