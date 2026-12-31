package com.payengine.gateway.support;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.payengine.gateway.route.DownstreamService;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/** Six servers in the place of the services. Each one says who it is. */
public final class Downstream {

    private static Downstream shared;

    private final Map<DownstreamService, WireMockServer> servers = new EnumMap<>(DownstreamService.class);

    private Downstream() {
        for (DownstreamService service : DownstreamService.values()) {
            WireMockServer server = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
            server.start();
            servers.put(service, server);
        }
    }

    public static synchronized Downstream shared() {
        if (shared == null) {
            shared = new Downstream();
        }
        shared.reset();
        return shared;
    }

    public void reset() {
        servers.forEach((service, server) -> {
            server.resetAll();
            server.stubFor(any(anyUrl()).atPriority(10)
                    .willReturn(okJson("{\"service\": \"%s\"}".formatted(service))));
        });
    }

    public WireMockServer server(DownstreamService service) {
        return servers.get(service);
    }

    public WireMockServer payment() {
        return server(DownstreamService.PAYMENT);
    }

    public List<LoggedRequest> requests() {
        List<LoggedRequest> requests = new ArrayList<>();
        servers.values().forEach(server -> requests.addAll(server.findAll(anyRequestedFor(anyUrl()))));
        return requests;
    }

    public List<String> asArguments() {
        return servers.entrySet().stream().map(server -> "--%s_SERVICE_URL=http://127.0.0.1:%d".formatted(
                server.getKey().name().toUpperCase(Locale.ROOT), server.getValue().port())).toList();
    }
}
