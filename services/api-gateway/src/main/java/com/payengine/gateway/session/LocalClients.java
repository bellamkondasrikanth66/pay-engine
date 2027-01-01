package com.payengine.gateway.session;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;

import org.springframework.http.server.reactive.ServerHttpRequest;

/** Recognises requests that were sent directly from this computer. The services have the same rule. */
final class LocalClients {

    private static final List<String> PROXY_HEADERS = List.of("Forwarded", "Via", "X-Forwarded-For",
            "X-Forwarded-Host", "X-Forwarded-Port", "X-Forwarded-Prefix", "X-Forwarded-Proto", "X-Real-IP");

    /** Any other name could be a website's that was made to point to this computer. */
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private LocalClients() {
    }

    static boolean isLoopback(String address) {
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        }
        catch (UnknownHostException ex) {
            return false;
        }
    }

    static boolean isLocal(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        InetSocketAddress host = request.getHeaders().getHost();
        return remote != null && remote.getAddress() != null && remote.getAddress().isLoopbackAddress()
                && host != null && LOCAL_NAMES.contains(host.getHostString())
                && !isForwarded(request);
    }

    /** Whether the request came through a proxy, as all requests of visitors do on a server. */
    static boolean isForwarded(ServerHttpRequest request) {
        return PROXY_HEADERS.stream().anyMatch(request.getHeaders()::containsHeader);
    }
}
