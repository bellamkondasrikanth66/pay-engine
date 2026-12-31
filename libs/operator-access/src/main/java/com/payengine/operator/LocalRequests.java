package com.payengine.operator;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

/** Recognises requests that were sent directly from the computer that runs this service. */
public final class LocalRequests {

    /** Added by proxies, such as an API gateway that would make this function reachable from outside. */
    private static final List<String> PROXY_HEADERS = List.of("Forwarded", "Via", "X-Forwarded-For",
            "X-Forwarded-Host", "X-Forwarded-Port", "X-Forwarded-Prefix", "X-Forwarded-Proto", "X-Real-IP");

    /** Any other name could be a website's that was made to point to this computer. */
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1",
            "0:0:0:0:0:0:0:1", "[0:0:0:0:0:0:0:1]");

    private LocalRequests() {
    }

    public static boolean isLocal(HttpServletRequest request) {
        try {
            return InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()
                    && LOCAL_NAMES.contains(request.getServerName())
                    && PROXY_HEADERS.stream().allMatch(name -> request.getHeader(name) == null);
        }
        catch (UnknownHostException ex) {
            return false;
        }
    }
}
