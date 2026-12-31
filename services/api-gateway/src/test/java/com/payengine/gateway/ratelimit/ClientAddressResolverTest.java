package com.payengine.gateway.ratelimit;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientAddressResolverTest {

    @ParameterizedTest
    @CsvSource({"127.0.0.1, loopback", "::1, loopback", "127.8.9.1, loopback", "203.0.113.7, 203.0.113.7",
            "::ffff:203.0.113.7, 203.0.113.7", "2001:db8:1:2:3:4:5:6, 2001:db8:1:2:0:0:0:0/64",
            "2001:db8:1:2:ffff:ffff:ffff:ffff, 2001:db8:1:2:0:0:0:0/64",
            "2001:db8:1:3:3:4:5:6, 2001:db8:1:3:0:0:0:0/64"})
    void clientsAreIdentifiedByTheirNetworkAddress(String address, String identity) throws Exception {
        assertThat(ClientAddressResolver.identify(InetAddress.getByName(address))).isEqualTo(identity);
    }

    /** The proxy has the address 172.18.0.5, and there is a second one at 172.18.0.9. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            172.18.0.5   | 203.0.113.7                       | 203.0.113.7
            172.18.0.5   | 203.0.113.7, 172.18.0.9           | 203.0.113.7
            172.18.0.5   | 198.51.100.1, 203.0.113.7         | 203.0.113.7
            172.18.0.5   | -                                 | 172.18.0.5
            172.18.0.5   | localhost                         | unknown
            172.18.0.5   | 198.51.100.1, <script>            | unknown
            203.0.113.99 | 198.51.100.1                      | 203.0.113.99
            172.19.0.5   | 198.51.100.1                      | 172.19.0.5
            """)
    void onlyKnownProxiesNameTheClient(String remote, String forwarded, String identity) {
        assertThat(resolve("172.18.0.0/16", remote, forwarded)).isEqualTo(identity);
    }

    @Test
    void nobodyIsBelievedByDefault() {
        assertThat(resolve("", "172.18.0.5", "203.0.113.7")).isEqualTo("172.18.0.5");
    }

    @ParameterizedTest
    @ValueSource(strings = {"proxy.example", "0.0.0.0/0", "172.18.0.0/33", "::/0"})
    void doubtfulProxyIsRefused(String proxy) {
        assertThatThrownBy(() -> resolve(proxy, "172.18.0.5", null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GATEWAY_TRUSTED_PROXIES");
    }

    private static String resolve(String proxies, String remote, String forwarded) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.get("/")
                .remoteAddress(new InetSocketAddress(remote, 40_000));
        if (forwarded != null) {
            request.header("X-Forwarded-For", forwarded);
        }
        return new ClientAddressResolver(proxies.isEmpty() ? List.of() : List.of(proxies))
                .resolve(MockServerWebExchange.from(request));
    }
}
