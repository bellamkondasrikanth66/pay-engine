package com.payengine.gateway.ratelimit;

import java.net.InetAddress;
import java.net.UnknownHostException;

import org.springframework.util.Assert;

/** A single address, or a network such as {@code 172.18.0.0/16}. */
record AddressRange(InetAddress network, int prefixLength) {

    static AddressRange parse(String text) {
        String[] parts = text.split("/", 2);
        InetAddress network = parseAddress(parts[0]);
        Assert.isTrue(network != null, () -> "GATEWAY_TRUSTED_PROXIES must list addresses or networks such as "
                + "172.18.0.0/16, but contains " + text);
        int bits = network.getAddress().length * 8;
        int prefixLength = parts.length == 1 ? bits : Integer.parseInt(parts[1]);
        Assert.isTrue(prefixLength >= 8 && prefixLength <= bits,
                () -> "GATEWAY_TRUSTED_PROXIES contains a network that is too large: " + text);
        return new AddressRange(network, prefixLength);
    }

    /** Never looks up a name. Returns null for anything else than an address. */
    static InetAddress parseAddress(String text) {
        if (!text.matches("[0-9.]{7,15}|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*")) {
            return null;
        }
        try {
            return InetAddress.getByName(text);
        }
        catch (UnknownHostException ex) {
            return null;
        }
    }

    boolean contains(InetAddress address) {
        byte[] expected = network.getAddress();
        byte[] actual = address.getAddress();
        if (expected.length != actual.length) {
            return false;
        }
        for (int bit = 0; bit < prefixLength; bit++) {
            int mask = 0x80 >> bit % 8;
            if ((expected[bit / 8] & mask) != (actual[bit / 8] & mask)) {
                return false;
            }
        }
        return true;
    }
}
