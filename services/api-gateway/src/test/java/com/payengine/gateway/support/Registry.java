package com.payengine.gateway.support;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.payengine.gateway.route.DownstreamService;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

/** What the account service answers about demo workspaces. */
public class Registry {

    public static final String PATH = "/internal/v1/demo-workspaces";

    public static final String LAUNCHES = PATH + "/launches/.*";

    private final WireMockServer server;

    public Registry(Downstream downstream) {
        this.server = downstream.server(DownstreamService.ACCOUNT);
        server.stubFor(any(urlPathMatching(PATH + "/.*")).atPriority(9).willReturn(aResponse().withStatus(404)));
    }

    /** The next launch creates this workspace. */
    public void launches(UUID id, String status) {
        server.stubFor(put(urlPathMatching(LAUNCHES)).willReturn(workspace(id, 1, status, Duration.ofMinutes(30))));
        has(id, 1, status);
    }

    public void knowsLaunch(UUID id) {
        server.stubFor(get(urlPathMatching(LAUNCHES)).willReturn(workspace(id, 1, "READY", Duration.ofMinutes(30))));
    }

    public void has(UUID id, int generation, String status) {
        server.stubFor(get(urlPathMatching(PATH + "/" + id))
                .willReturn(workspace(id, generation, status, Duration.ofMinutes(30))));
        server.stubFor(post(urlPathMatching(PATH + "/" + id + "/retirement")).willReturn(aResponse().withStatus(204)));
    }

    public void extendsBy(UUID id, Duration duration) {
        server.stubFor(post(urlPathMatching(PATH + "/" + id + "/extension"))
                .willReturn(workspace(id, 1, "READY", duration)));
    }

    public void replaces(UUID old, UUID next, int generation, String status) {
        server.stubFor(post(urlPathMatching(PATH + "/" + old + "/replacement"))
                .willReturn(workspace(next, generation, status, Duration.ofMinutes(30))));
        has(next, generation, status);
    }

    public void refuses(String path, int status, String code, String detail) {
        server.stubFor(any(urlPathMatching(path)).atPriority(1).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/problem+json")
                .withBody("{\"code\": \"%s\", \"detail\": \"%s\"}".formatted(code, detail))));
    }

    public int requests(String method, String path) {
        return (int) server.findAll(anyRequestedFor(urlPathMatching(path))).stream()
                .filter(request -> request.getMethod().getName().equals(method)).count();
    }

    public static ResponseDefinitionBuilder workspace(UUID id, int generation, String status, Duration idle) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return aResponse().withHeader("Content-Type", "application/json").withBody("""
                {"id": "%s", "generation": %d, "status": "%s", "stage": "ACCOUNTS", "createdAt": "%s",
                 "expiresAt": "%s", "endsAt": "%s"}""".formatted(id, generation, status, now, now.plus(idle),
                now.plus(Duration.ofHours(2))));
    }
}
