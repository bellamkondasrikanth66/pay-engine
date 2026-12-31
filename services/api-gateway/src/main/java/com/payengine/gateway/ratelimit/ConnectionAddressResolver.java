package com.payengine.gateway.ratelimit;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Uses the address at the other end of the connection. Headers such as {@code X-Forwarded-For} are
 * ignored, because everyone can send them. Behind a proxy, all clients would therefore share a quota.
 */
@Component
class ConnectionAddressResolver implements ClientIdentityResolver {

    @Override
    public String resolve(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : identify(remote.getAddress());
    }

    static String identify(InetAddress address) {
        if (address.isLoopbackAddress()) {
            // Browsers may reach this computer as 127.0.0.1 or as ::1.
            return "loopback";
        }
        if (address instanceof Inet6Address) {
            // A single client usually has a whole /64 network, with more addresses than keys fit into Redis.
            byte[] network = Arrays.copyOf(Arrays.copyOf(address.getAddress(), 8), 16);
            try {
                return InetAddress.getByAddress(network).getHostAddress() + "/64";
            }
            catch (UnknownHostException ex) {
                throw new IllegalStateException(ex);
            }
        }
        return address.getHostAddress();
    }
}
