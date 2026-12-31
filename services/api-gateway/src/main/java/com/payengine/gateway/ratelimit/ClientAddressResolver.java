package com.payengine.gateway.ratelimit;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

import com.payengine.gateway.GatewayProperties;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Finds the address that a request came from. Everyone can send {@code X-Forwarded-For}, so the
 * header only counts if a known proxy has sent the request. Without that setting, all clients behind a
 * proxy would share a quota.
 */
@Component
class ClientAddressResolver {

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final List<AddressRange> trustedProxies;

    @Autowired
    ClientAddressResolver(GatewayProperties properties) {
        this(properties.trustedProxies());
    }

    ClientAddressResolver(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies.stream().map(AddressRange::parse).toList();
    }

    String resolve(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        InetAddress address = remote.getAddress();
        List<String> forwarded = exchange.getRequest().getHeaders().getValuesAsList(FORWARDED_FOR);
        // Each proxy adds the address that it saw at the end. Whatever the client itself has written
        // comes before the first address that is not a proxy's.
        for (int i = forwarded.size() - 1; i >= 0 && isTrusted(address); i--) {
            address = AddressRange.parseAddress(forwarded.get(i));
            if (address == null) {
                return "unknown";
            }
        }
        return identify(address);
    }

    private boolean isTrusted(InetAddress address) {
        return trustedProxies.stream().anyMatch(range -> range.contains(address));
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
