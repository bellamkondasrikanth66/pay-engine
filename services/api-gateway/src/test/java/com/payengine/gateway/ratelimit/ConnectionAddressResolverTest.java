package com.payengine.gateway.ratelimit;

import java.net.InetAddress;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ConnectionAddressResolverTest {

    @ParameterizedTest
    @CsvSource({"127.0.0.1, loopback", "::1, loopback", "127.8.9.1, loopback", "203.0.113.7, 203.0.113.7",
            "::ffff:203.0.113.7, 203.0.113.7", "2001:db8:1:2:3:4:5:6, 2001:db8:1:2:0:0:0:0/64",
            "2001:db8:1:2:ffff:ffff:ffff:ffff, 2001:db8:1:2:0:0:0:0/64",
            "2001:db8:1:3:3:4:5:6, 2001:db8:1:3:0:0:0:0/64"})
    void clientsAreIdentifiedByTheirNetworkAddress(String address, String identity) throws Exception {
        assertThat(ConnectionAddressResolver.identify(InetAddress.getByName(address))).isEqualTo(identity);
    }
}
